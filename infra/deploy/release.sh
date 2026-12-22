#!/usr/bin/env bash
# GitHub Actions에서 실행한다. SSM으로 서버에 배포 명령을 보내고 끝날 때까지 기다린다(서버의 SSH 포트를 열지 않는다).
# 필요한 환경 변수: IMAGE, INSTANCE, GITHUB_SHA, GITHUB_REPOSITORY
set -euo pipefail
dir=/opt/danyeoolgae/releases/$GITHUB_SHA
raw=https://raw.githubusercontent.com/$GITHUB_REPOSITORY/$GITHUB_SHA/infra/deploy

params=$(jq -n --arg dir "$dir" --arg raw "$raw" --arg image "$IMAGE" '{
  executionTimeout: ["600"],
  commands: [
    "set -eu",
    "mkdir -p \($dir)",
    "curl -fsSL \($raw)/compose.yml -o \($dir)/compose.yml",
    "curl -fsSL \($raw)/deploy.sh -o \($dir)/deploy.sh",
    "aws ecr get-login-password --region ap-northeast-2 | docker login --username AWS --password-stdin \($image | split("/")[0])",
    "bash \($dir)/deploy.sh \($dir) \($image)"
  ]}')
id=$(aws ssm send-command --instance-ids "$INSTANCE" --document-name AWS-RunShellScript --parameters "$params" --query Command.CommandId --output text)

for _ in $(seq 1 125); do
  sleep 5
  status=$(aws ssm get-command-invocation --command-id "$id" --instance-id "$INSTANCE" --query Status --output text 2>/dev/null || echo Pending)
  case $status in
    Pending | InProgress | Delayed) ;;
    *) break ;;
  esac
done
aws ssm get-command-invocation --command-id "$id" --instance-id "$INSTANCE" --query '[StandardOutputContent, StandardErrorContent]' --output text
echo "배포 결과: $status"
[ "$status" = Success ]
