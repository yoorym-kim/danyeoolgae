#!/usr/bin/env bash
# 비밀 파일(.env, *.key, *.pem) 편집을 막는다. .env.example은 허용.
f=$(python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get("tool_input",{}).get("file_path",""))' 2>/dev/null)
case "$(basename "$f")" in
  .env.example) exit 0 ;;
  .env|.env.*|*.key|*.pem) echo "비밀 파일은 직접 수정하지 않습니다: $f" >&2; exit 2 ;;
esac
exit 0
