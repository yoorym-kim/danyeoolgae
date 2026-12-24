"""SQS를 폴링해 분석을 실행한다. 온프레미스 GPU 서버에서 밖으로 나가는 통신만 쓴다."""
import logging
import os
import tempfile
import time

import boto3
from botocore.exceptions import BotoCoreError, ClientError

from . import analyzer, zones
from .api_client import ApiClient
from .config import load
from .handler import handle_message

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("worker")

RECONNECT_SEC = 30
RETRY_SEC = 300  # 실패한 분석을 다시 시도할 때까지. 큐의 기본값(30분)을 다 기다리지 않는다


def run() -> None:
    cfg = load()
    sqs = boto3.client("sqs", region_name=cfg.region)
    s3 = boto3.client("s3", region_name=cfg.region)
    api = ApiClient(cfg.api_base, cfg.worker_token)

    def download(key: str) -> str:
        path = os.path.join(tempfile.gettempdir(), os.path.basename(key))
        s3.download_file(cfg.bucket, key, path)
        return path

    def upload(key: str, jpg: bytes) -> None:
        s3.put_object(Bucket=cfg.bucket, Key=key, Body=jpg, ContentType="image/jpeg")

    log.info("워커 시작: 큐를 폴링합니다.")
    while True:
        try:
            poll(sqs, cfg.queue_url, lambda body, count: handle_message(
                body, count, api, download, upload, analyzer.analyze, analyzer.model_version, cfg.max_attempts, zones.suggest))
        except (BotoCoreError, ClientError):  # 네트워크가 끊겨도 워커는 꺼지지 않고 다시 연결한다
            log.exception("큐에 연결하지 못함, %s초 뒤 다시 시도", RECONNECT_SEC)
            time.sleep(RECONNECT_SEC)


def poll(sqs, queue_url: str, handle) -> None:
    """메시지를 한 번 받아 처리한다. 실패한 것은 큐에 두고 잠시 뒤 다시 받는다."""
    resp = sqs.receive_message(
        QueueUrl=queue_url, MaxNumberOfMessages=1, WaitTimeSeconds=20,
        AttributeNames=["ApproximateReceiveCount"],
        VisibilityTimeout=1800,  # 긴 영상 처리 시간보다 길게
    )
    for m in resp.get("Messages", []):
        if handle(m["Body"], int(m["Attributes"]["ApproximateReceiveCount"])):
            sqs.delete_message(QueueUrl=queue_url, ReceiptHandle=m["ReceiptHandle"])
        else:
            try:
                sqs.change_message_visibility(QueueUrl=queue_url, ReceiptHandle=m["ReceiptHandle"], VisibilityTimeout=RETRY_SEC)
            except ClientError as e:  # 권한을 아직 추가하지 않은 계정. 큐의 기본값이 지나면 다시 받는다
                log.warning("재시도 시각을 당기지 못함: %s", e.response["Error"]["Code"])


if __name__ == "__main__":
    run()
