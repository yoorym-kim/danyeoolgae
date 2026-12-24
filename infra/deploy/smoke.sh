#!/usr/bin/env bash
# CI에서 배포 구성을 실제로 띄워 본다: 새 버전 배포, HTTPS 응답, 실패한 버전의 되돌리기.
# 사용법: smoke.sh <API 이미지>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ROOT=$(mktemp -d)
export ROOT
# GitHub 실행 서버의 443 포트가 이미 쓰이고 있을 때가 있어 검사에서만 다른 포트를 연다
cat > "$ROOT/.env" <<EOF
API_DOMAIN=localhost
APP_PUBLIC_URL=https://front.example
AWS_REGION=ap-northeast-2
S3_BUCKET=smoke
SQS_QUEUE_URL=https://sqs.ap-northeast-2.amazonaws.com/000000000000/smoke
DB_PASSWORD=$(openssl rand -hex 24)
JWT_SECRET=$(openssl rand -hex 48)
WORKER_API_TOKEN=$(openssl rand -hex 32)
HTTP_PORT=18080
HTTPS_PORT=18443
EOF
# AWS 이미지 저장소가 거절하면(429) Docker Hub의 같은 공식 이미지를 받아 이름만 맞춘다
for i in postgres:16 caddy:2-alpine; do
  docker pull -q "public.ecr.aws/docker/library/$i" || { docker pull -q "$i" && docker tag "$i" "public.ecr.aws/docker/library/$i"; }
done

release() { mkdir -p "$ROOT/$1" && cp "$here/compose.yml" "$ROOT/$1/" && bash "$here/deploy.sh" "$ROOT/$1" "$2"; }
healthy() { curl -kfsS --retry 10 --retry-delay 2 --retry-all-errors https://localhost:18443/api/v1/health; echo; }

release good "$1"
healthy
keys() { grep "^VAPID_" "$ROOT/.env" | sha256sum; }
[ "$(grep -cE "^VAPID_(PUBLIC|PRIVATE)_KEY=.+" "$ROOT/.env")" = 2 ]  # 푸시 키를 만들어 넣었다
made=$(keys)
curl -ksI https://localhost:18443/api/v1/health | grep -i "^strict-transport-security"  # 다음부터 HTTPS로만 접속
[ "$(curl -ks -o /dev/null -w '%{http_code}' https://localhost:18443/actuator/health)" = 404 ]  # /api 밖은 공개하지 않는다

printf 'FROM %s\nENTRYPOINT ["false"]\n' "$1" | docker build -q -t broken -
if WAIT_SEC=30 release bad broken; then echo "실패한 버전이 배포 성공으로 처리됐습니다."; exit 1; fi
[ "$(readlink "$ROOT/current")" = "$ROOT/good" ]
[ "$(keys)" = "$made" ]  # 다시 배포해도 푸시 키를 바꾸지 않는다
healthy
echo "배포와 되돌리기 확인 완료"
