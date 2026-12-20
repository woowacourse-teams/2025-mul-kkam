#!/usr/bin/env bash
# 측정용 가짜 Firebase 서비스 계정 키를 만든다. 실제 프로젝트와 연결되지 않는 키라 FCM 호출은 불가하고,
# 앱 시작 시 FirebaseConfig가 키 형식을 파싱하는 것만 통과시킨다. (전송은 NoOpFcmClient로 끊음)
set -euo pipefail
TMP=$(mktemp -d)
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$TMP/key.pem" 2>/dev/null
python3 - "$TMP/key.pem" <<'PY'
import json, sys, base64
key = open(sys.argv[1]).read()
sa = {
  "type": "service_account", "project_id": "perf-dummy", "private_key_id": "dummy",
  "private_key": key, "client_email": "perf@perf-dummy.iam.gserviceaccount.com",
  "client_id": "0", "token_uri": "https://oauth2.googleapis.com/token"
}
print(base64.b64encode(json.dumps(sa).encode()).decode())
PY
rm -rf "$TMP"
