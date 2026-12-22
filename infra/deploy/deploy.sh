#!/usr/bin/env bash
# 배포 서버에서 새 버전을 띄운다. 180초 안에 정상 응답하지 않으면 직전 버전으로 되돌리고 실패로 끝낸다.
# DB 마이그레이션은 되돌리지 않으므로, 컬럼 삭제처럼 이전 버전이 동작하지 못하는 변경은 두 번에 나눠 배포한다.
# 사용법: deploy.sh <새 버전 폴더(compose.yml이 있는 곳)> <API 이미지>
set -euo pipefail
ROOT=${ROOT:-/opt/danyeoolgae}
new=$1
image=$2

up() {
  docker compose --env-file "$ROOT/.env" --env-file "$1/release.env" -f "$1/compose.yml" up -d --remove-orphans --wait --wait-timeout "${WAIT_SEC:-180}"
}

echo "API_IMAGE=$image" > "$new/release.env"
previous=$(readlink "$ROOT/current" || true)
if up "$new"; then
  ln -sfn "$new" "$ROOT/current"
  docker image prune -af --filter "until=168h" > /dev/null
  echo "배포 완료: $image"
  exit 0
fi
docker compose --env-file "$ROOT/.env" --env-file "$new/release.env" -f "$new/compose.yml" logs --tail 80 api || true
if [ -n "$previous" ]; then
  echo "새 버전이 정상 응답하지 않아 직전 버전으로 되돌립니다: $previous"
  WAIT_SEC=180 up "$previous"
fi
exit 1
