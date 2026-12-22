"""SQS를 폴링해 분석을 실행한다. 온프레미스 GPU 서버에서 밖으로 나가는 통신만 쓴다."""
import logging
import os
import tempfile

import boto3

from . import analyzer
from .api_client import ApiClient
from .config import load
from .handler import handle_message

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("worker")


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
        resp = sqs.receive_message(
            QueueUrl=cfg.queue_url, MaxNumberOfMessages=1, WaitTimeSeconds=20,
            AttributeNames=["ApproximateReceiveCount"],
            VisibilityTimeout=1800,  # 긴 영상 처리 시간보다 길게
        )
        for m in resp.get("Messages", []):
            count = int(m["Attributes"]["ApproximateReceiveCount"])
            done = handle_message(m["Body"], count, api, download, upload, analyzer.analyze, analyzer.MODEL_VERSION, cfg.max_attempts)
            if done:
                sqs.delete_message(QueueUrl=cfg.queue_url, ReceiptHandle=m["ReceiptHandle"])


if __name__ == "__main__":
    run()
