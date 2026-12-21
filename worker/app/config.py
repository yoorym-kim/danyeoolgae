"""환경 변수 설정. 키·토큰은 코드에 두지 않고 .env 또는 환경 변수에서만 읽는다."""
import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Config:
    api_base: str
    worker_token: str
    queue_url: str
    bucket: str
    region: str
    max_attempts: int = 3


def load() -> Config:
    def need(name: str) -> str:
        v = os.environ.get(name)
        if not v:
            raise RuntimeError(f"환경 변수 {name}가 필요합니다.")
        return v

    return Config(
        api_base=need("API_BASE_URL").rstrip("/"),
        worker_token=need("WORKER_API_TOKEN"),
        queue_url=need("SQS_QUEUE_URL"),
        bucket=need("S3_BUCKET"),
        region=os.environ.get("AWS_REGION", "ap-northeast-2"),
    )
