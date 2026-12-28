# 배포

| 부분 | 위치 | 반영 방법 |
|---|---|---|
| 화면(`danyeoolgae-front`) | Vercel | `main` 머지 → Vercel이 자동 배포 |
| API, DB, HTTPS | AWS EC2 한 대(Docker Compose) | `main` 머지 → 테스트 통과 → GitHub Actions가 자동 배포 |
| 영상 저장소, 분석 요청 큐 | AWS S3, SQS | `infra/deploy/aws.yml`로 한 번 생성 |
| 분석 워커, 모델 가중치 | GPU 서버 | 직접: `git pull` 또는 가중치 교체 후 워커 재시작 |

## 자동 배포 순서 (`.github/workflows/ci.yml`)
1. PR과 `main`에서 테스트를 실행하고, 배포 구성을 실제 PostgreSQL로 띄워 본다(`smoke.sh`).
2. `main`이면 API 이미지를 만들어 ECR에 올린다.
3. SSM으로 서버에 배포 명령을 보낸다. 180초 안에 정상 응답하지 않으면 직전 버전으로 되돌리고 Actions를 실패로 표시한다(`deploy.sh`).

- GitHub에 AWS 비밀 키를 저장하지 않는다. `main`의 워크플로만 임시 권한을 받는다(OIDC).
- 서버의 SSH 포트를 열지 않는다. 접속은 AWS 콘솔의 Session Manager를 쓴다.
- 배포하는 동안 API가 수십 초 끊길 수 있다.
- DB 마이그레이션은 되돌리지 않는다.
- GitHub 변수 `AWS_DEPLOY_ROLE_ARN`이 없으면 배포 단계는 건너뛴다. 지우면 자동 배포가 멈춘다.

## 처음 한 번 준비 (레포 주인이 직접)
비용이 드는 자원을 만든다. EC2(`t3.small`), 디스크 20GB, 공인 IP는 켜 두는 동안 계속 과금된다. AWS 루트 계정에는 MFA를 켜고, 스택을 만들 때 `AlertEmail`에 이메일을 넣어 예산 알림을 받는다(기본 월 30달러의 80%).

**AWS 무료 플랜이면** 만료일이 되거나 크레딧을 다 쓰는 순간 서비스를 쓸 수 없고 계정이 닫힌다(데이터도 사라진다). 예산 알림은 크레딧을 빼지 않은 사용액으로 계산하므로, 알림을 받으면 남은 크레딧을 확인하고 유료 플랜으로 바꾸거나 DB를 백업한다.

1. **Vercel**: `danyeoolgae-front` 레포를 가져와 배포하고 주소를 확인한다. 이때는 API가 없어 로그인되지 않는다.
2. **AWS**: 서울 리전(`ap-northeast-2`)의 CloudFormation에서 `infra/deploy/aws.yml`을 올려 스택을 만든다. `FrontUrl`에 1의 주소를 끝의 `/` 없이 넣는다. 도메인이 없으면 `ApiDomain`은 비운다(`<IP>.sslip.io`를 쓴다).
3. **GitHub**: `danyeoolgae` → Settings → Secrets and variables → Actions → **Variables**에 스택의 Outputs 값을 넣는다.
   | 변수 | Outputs |
   |---|---|
   | `ECR_REPOSITORY` | `ImageRepository` |
   | `EC2_INSTANCE_ID` | `InstanceId` |
   | `AWS_DEPLOY_ROLE_ARN` | `DeployRoleArn` (마지막에 넣는다) |
4. **첫 배포**: Actions에서 `main`의 최근 CI를 다시 실행한다. 끝나면 `ApiBaseUrl` 뒤에 `/health`를 붙여 열어 본다.
5. **화면 연결**: Vercel 환경 변수 `VITE_API_BASE_URL`에 `ApiBaseUrl` 값을 넣고 다시 배포한다.
6. **워커**: IAM 사용자 `WorkerUserName`의 액세스 키를 만들어 GPU 서버에만 둔다. 아래 환경 변수를 넣고 `worker/`에서 `python -m app.main`을 실행한다.
   - `API_BASE_URL`: `ApiBaseUrl`에서 `/api/v1`을 뺀 주소
   - `S3_BUCKET`, `SQS_QUEUE_URL`, `AWS_REGION=ap-northeast-2`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`
   - `WORKER_API_TOKEN`: 서버의 `/opt/danyeoolgae/.env`에 있는 값
   - `BEHAVIOR_WEIGHTS`: 강아지 행동 모델 `best.pt` 경로
   - `BEHAVIOR_WEIGHTS_CAT`: 고양이 행동 모델 `best.pt` 경로. 없으면 고양이의 눕기·앉기·그루밍을 구분하지 못한다
   - 화면이 없는 서버에서 `libGL.so.1` 오류가 나면 OpenCV를 화면 없는 판으로 바꾼다. `requirements-model.txt`를 다시 설치하면 이것도 다시 한다.
     ```bash
     pip uninstall -y opencv-python && pip install --force-reinstall opencv-python-headless
     ```

키와 토큰은 대화창, 이슈, 커밋에 붙여 넣지 않는다.

### GPU를 쓸 수 없을 때
워커는 GPU가 없으면 CPU로 분석한다. 켤 때 장치를 정하므로, 쓰는 중에 GPU가 끊기면 워커를 다시 시작한다. 그동안 올린 영상은 큐에서 기다린다.

- 12/28에 GPU가 없는 4코어 컴퓨터에서 12초 영상으로 확인했다. 프레임 60장에서 아이를 찾는 데 8.4초(모델을 여는 시간 포함), 2초 구간의 행동 분류에 0.12초가 걸렸다.
- 이 값으로 계산하면 10분 영상에 8분쯤 걸린다. 긴 영상으로 재거나 실제 서버에서 확인한 값은 아니다.
- 리포트, 추세, 공유는 저장한 결과를 읽으므로 워커가 꺼져 있어도 된다. 새 분석과 구역 자동 찾기만 워커가 필요하다.
- 워커는 한 대만 켠다. 분석이 30분(큐의 대기 시간)을 넘으면 다른 워커가 같은 영상을 또 받을 수 있다. 긴 영상을 분석하는 동안에는 뒤에 올린 영상과 구역 찾기가 기다린다.

## 쉬운 설명 켜기 (선택, 이슈 54)
리포트 숫자를 Claude API로 서너 문장으로 풀어 준다. 서버 `/opt/danyeoolgae/.env`에 아래 두 줄을 넣고 다시 배포하면 켜지고, 하나라도 비어 있으면 화면에 나오지 않는다.
- `ANTHROPIC_API_KEY`: 서버에만 둔다. 콘솔에서 이 키의 월 사용 한도도 정해 둔다
- `CLAUDE_MODEL`: 쓸 모델 이름. `effort` 설정을 받는 모델이어야 한다

보호자가 버튼을 누를 때만 보내고 결과를 저장해 다시 쓴다. 다시 만드는 것까지 세어 하루에 가구당 10번, 전체 100번까지 부른다(`NarrativeService`).

같은 값으로 AI 대화도 켜진다. 보호자가 잘못된 부분을 말하면 고칠 구간을 제안하고, 보호자가 확인해야 적용된다. 가구당 하루 20번, 전체 200번까지 답한다(`ChatService`). 쓸 수 없는 답이면 한 번 더 물으므로 실제 호출은 두 배까지 늘 수 있다. 답의 모양을 JSON으로 정해 받으므로 구조화 출력을 지원하는 모델이어야 한다. 한도는 메모리에서 세어 서버를 다시 띄우면 0부터 센다.

## 이메일 확인과 카카오 로그인 켜기 (선택)
서버 `/opt/danyeoolgae/.env`에 값을 넣고 다시 배포하면 켜진다. 비어 있으면 이메일과 비밀번호만으로 가입한다.

| 기능 | 준비 | 넣을 값 |
|---|---|---|
| 가입 이메일 확인 | 보내는 데 쓸 메일 계정. Gmail은 2단계 인증을 켜고 앱 비밀번호를 만든다 | `MAIL_HOST=smtp.gmail.com`, `MAIL_USERNAME`, `MAIL_PASSWORD` |
| 카카오 로그인 | [Kakao Developers](https://developers.kakao.com)에서 앱을 만들고 카카오 로그인을 켠다. Redirect URI에 `<화면 주소>/login/kakao`를 등록하고 클라이언트 시크릿을 만든다 | `KAKAO_CLIENT_ID`(REST API 키), `KAKAO_CLIENT_SECRET` |

- 카카오에서는 회원번호와, 카카오가 확인한 이메일만 받아 저장한다. 한 이메일에는 계정을 하나만 만든다. 이미 다른 방법으로 가입했으면 합치지 않고 그 방법으로 로그인하라고 알린다.
- **이메일은 카카오 앱에서 동의항목을 켜야 온다.** 켜지 않아도 로그인은 되지만 같은 이메일로 이메일 가입을 또 하는 것을 막지 못한다. 순서: 앱 > 일반 > 비즈니스 정보에서 개인 개발자 비즈 앱으로 전환 → 카카오 로그인 > 동의항목 > 카카오계정(이메일)을 필수 동의로 설정.
- 켜기 전에 가입한 카카오 계정은 다음에 카카오로 로그인할 때 이메일이 채워진다.
- 탈퇴해도 카카오 쪽 연결은 남는다. 사용자가 카카오계정의 연결된 서비스에서 직접 끊어야 한다.
- 인증코드는 10분, 인증한 뒤에는 30분 동안 쓸 수 있다. 하루에 이메일마다 5번, 전체 300번까지 보낸다(`EmailCodes`).

## 푸시 알림
표준 Web Push로 보낸다. 웹앱이라 브라우저 표준이면 되고 iOS 16.4부터 홈 화면에 추가한 앱도 같은 방식이라, Firebase SDK와 구글 프로젝트가 필요한 FCM은 쓰지 않는다.
- 서버를 증명하는 키(VAPID)는 배포할 때 서버 `/opt/danyeoolgae/.env`에 `VAPID_`로 시작하는 줄이 없으면 `deploy.sh`가 한 번 만들어 넣는다. 사람이 할 일은 없고, 값은 배포 기록에 남지 않는다.
- **키를 바꾸거나 잃으면 이미 푸시를 켠 브라우저에 보낼 수 없다.** 서버를 옮길 때는 `.env`의 두 값도 함께 옮긴다. 끄려면 줄을 지우지 말고 값을 비운 뒤 다시 배포한다.
- 두 값이 짝이 아니거나 모양이 틀리면 API가 시작하지 않아 배포가 되돌아간다.
- 요청은 크롬, 파이어폭스, 사파리, 엣지의 푸시 서버로만 보낸다(`WebPush`). 다른 푸시 서버를 쓰는 브라우저는 푸시를 켤 수 없다.
- 보내지 못하면 1분, 5분, 30분 뒤에 다시 보내고 포기한다. 앱 안 알림은 푸시와 상관없이 남는다.
- 내 PC에서 켜 보려면 아래 명령으로 키를 만들어 `VAPID_PRIVATE_KEY`, `VAPID_PUBLIC_KEY` 환경 변수로 넣는다. 위가 비밀 키, 아래가 공개 키다.
  ```bash
  openssl ecparam -name prime256v1 -genkey -noout -outform DER -out vapid.key; tail -c +8 vapid.key | head -c 32 | openssl base64 -A | tr '+/' '-_' | tr -d '='; echo; tail -c 65 vapid.key | openssl base64 -A | tr '+/' '-_' | tr -d '='; echo; rm vapid.key
  ```

## 보안 설정 (이슈 33)
| 위치 | 설정 |
|---|---|
| S3 | 공개 차단, 저장 암호화(SSE-S3), HTTPS가 아닌 요청 거절. 버전 관리를 켜지 않아 지운 영상이 이전 버전으로 남지 않는다 |
| IAM | 서버, 배포, 워커 권한을 나눈다. 워커는 `sessions/`를 읽고 캡처(jpg)만 쓴다 |
| 서버 | 여는 포트는 80, 443뿐이고 접속은 Session Manager. DB는 밖으로 열지 않는다 |
| 화면 | 보안 헤더는 `danyeoolgae-front`의 `vercel.json`. 연결할 수 있는 주소를 API와 S3 버킷으로 제한하므로, 둘 중 하나가 바뀌면 함께 고친다 |

추가 요금이 드는 WAF, KMS 고객 관리형 키, Secrets Manager는 쓰지 않는다. AWS 계정에서 누가 무엇을 했는지는 CloudTrail 이벤트 기록(최근 90일)에서 본다.

## 테스트 계정 채우기

시연과 화면 확인에 쓸 계정에 강아지 세 마리, 길이가 12분에서 6시간까지 다른 영상 29개, 분석 결과를 넣는다. 영상과 결과는 같은 시간표로 지어낸 것이라 서로 맞고, 영상에는 `시연용 영상`이라고 적혀 있다. 영상은 레포에 올리지 않으므로 자료 폴더를 따로 받는다.

1. 사이트에서 새 계정으로 가입한다. 반려동물은 등록하지 않는다. 이미 반려동물이 있는 계정에는 넣지 않고 멈춘다.
2. 레포 루트에서 실행하고 이메일, 비밀번호, 서버의 `WORKER_API_TOKEN`을 넣는다. 비밀 값은 화면에 보이지 않는다.
   ```bash
   node infra/demo-account.mjs <자료 폴더> https://<API 주소>
   ```

- 결과를 워커 대신 스크립트가 보낸다. 같은 요청을 받은 실제 워커는 이미 끝난 기록이라 거절당하고, 워커 기록에 오류가 남지만 결과는 바뀌지 않는다.
- 이 계정의 기록에서 `다시 분석`을 누르면 실제 워커가 그림 영상을 분석해 결과가 바뀐다.
- 올린 지 30일이 지나면 다른 영상처럼 지워진다.
- 이 결과는 지어낸 값이므로 정확도나 성능의 근거로 쓰지 않는다.

## 지난 기록 채우기

이미 쓰고 있는 계정의 추세 화면을 시연할 때 쓴다. 강아지마다 지난 7주의 기록을 지어내 서른 개 안팎씩 넣는다. 지금 있는 기록과 영상은 바꾸지 않지만, 앞선 기록이 생기므로 그 기록의 점수와 `학습 중` 표시는 다시 매겨진다. `infra/demo-history.sql`을 서버에 내려받아 실행한다.

```bash
sudo docker exec -i danyeoolgae-postgres-1 psql -q -U danyeoolgae -d danyeoolgae -v email=<이메일> < demo-history.sql
sudo docker restart danyeoolgae-api-1
```

- 점수는 API가 다시 뜰 때 실제 규칙으로 매긴다. 다시 켜기 전에는 0점으로 보인다.
- 넣은 기록에는 영상과 장면 사진이 없고 `보관 기간이 지나 영상과 캡처를 지웠어요`라고 나온다. 알림도 만들지 않는다.
- 되돌리려면 첫 번째 명령에 `-v undo=1`을 더하고 API를 다시 켠다.
- 고양이에게는 넣지 않는다. 지어낸 값이므로 정확도의 근거로 쓰지 않는다.

## 운영 메모
- 서버의 설정은 `/opt/danyeoolgae/.env`에 있다. 화면 주소를 바꾸면 스택의 `FrontUrl`(S3 CORS)과 `.env`의 `APP_PUBLIC_URL`을 함께 바꾸고 다시 배포한다.
- 이어 올릴 때 S3에 올라간 파트를 물으려면 서버 역할에 `s3:ListMultipartUploadParts` 권한이 있어야 한다. 12/24 전에 만든 스택에는 없다. 스택을 갱신하는 대신 IAM 콘솔에서 이름에 `ServerRole`이 든 역할의 `api` 정책에 넣어도 된다. 없으면 화면이 브라우저 기록으로 이어 올린다.
- 화면은 `/api/v1/stream/events`로 분석 상태와 새 알림을 바로 받는다(SSE). 연결을 API 서버의 메모리에 두므로 서버를 두 대 이상으로 늘리면 서버끼리 이벤트를 나눌 방법이 필요하다. 끊기면 화면이 3~10초마다 직접 확인한다.
- 허용한 화면 주소는 하나다. Vercel의 PR 미리보기 주소에서는 API를 부를 수 없다.
- 분석 중에 API가 다시 떠도(배포 포함) 워커는 약 1분 동안 다시 보낸다. 실패한 분석은 5분 뒤에 다시 시도한다. 워커 계정에 `sqs:ChangeMessageVisibility` 권한이 없는 스택에서는 30분 뒤에 다시 시도한다.
- **스택을 갱신하기 전에 변경 세트에서 `Server`가 교체(Replacement)되는지 확인한다.** 교체되면 DB가 사라지므로 먼저 백업한다.
  ```bash
  docker exec danyeoolgae-postgres-1 pg_dump -U danyeoolgae danyeoolgae > backup.sql
  ```
- **문제가 생기면 메일 받기**: CloudFormation에서 `infra/deploy/monitoring.yml`로 스택을 하나 더 만든다. `InstanceId`와 `QueueName`은 기본 스택의 Outputs에서, `DeadLetterQueueName`은 SQS 콘솔에서 찾아 넣고, 받은 메일의 Confirm subscription을 누른다. 조건은 [부하 시험과 운영 알림](load-test.md)에 있다.
- 쓰지 않을 때는 스택을 삭제한다. 영상이 든 S3 버킷은 남으므로 따로 비우고 지운다.
- 원본 영상과 캡처는 올린 지 30일이 지나면 API 서버가 지운다. 기간은 서버 `.env`의 `VIDEO_RETENTION_DAYS`로 바꾼다.
