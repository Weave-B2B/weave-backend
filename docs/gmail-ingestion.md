# Gmail 자동 수집 (#111)

지정 발신자에게서 받은 메일을 변경 요청 원문으로 저장하고 Agent 1을 자동 실행한다.

## 흐름

```
Gmail ─watch─> Pub/Sub ─push─> POST /api/v1/mail/gmail/webhook (OIDC 검증, 즉시 응답)
  → history.list로 새 메시지 → 발신자 규칙(mail_sender_rule) 통과분만
  → 같은 thread CR 있으면 원문 추가 / 없으면 CR 생성 (request_channel=GMAIL_AUTO)
  → Agent 1 비동기 분해(requestDecomposition)
  → 결과에 function 항목 있으면 오케스트레이션 시작, 없으면 CR CLOSED
```

- 작업 주체(actor): Gmail을 연결한 구성원 (`mail_connection.company_member_id`)
- 중복 방지: `request_source.external_message_id` UNIQUE
- 회신(같은 thread): 원문 추가 후 재분석. Agent 1에 `thread_context`(이전 메일 최근 5통의 **요약**, 요약 전 원문은 본문)·`existing_items`(현재 항목)를 함께 보내고, 항목별 `action`으로 반영 — new 추가 / update 대상을 잇는 새 항목(`predecessorItemIds`로 이력 연결) / retract 대상 제외. 언급 없는 항목(수동 포함)은 유지. `action` 없는 응답(맥락 미지원 AI 서버)은 새 항목만 덧붙임
  - CLOSED CR → function 항목이 있으면 RECEIVED로 재개 + 오케스트레이션 시작
  - 진행 중 CR(Run 있음) → `needs_reanalysis=true`, 오케스트레이션 재실행은 PM 판단
- 프로젝트에 ACTIVE 기준선이 없으면 원문·CR만 저장하고 분석 보류(`needs_reanalysis=true`). 기준선 등록 후 검토 버전 생성·분해를 요청하면 아래 분기가 그대로 동작
- 재시도해도 실패하는 업무 오류 메일은 `FAILED`로 건너뜀 (뒤 메일이 막히지 않게)
- 첨부파일: 다음 PR

## 스키마 (V6)

- `request_source`: `external_message_id`(UNIQUE), `external_thread_id`(인덱스), `summary`(Agent 1 요약 1~3문장, 분해 때마다 갱신), `title`(Agent 1 목록용 제목 20자, V8·#115 — 변경요청 목록 `aiTitle`은 첫 메일 기준)
- `mail_connection`: 구성원당 1개, refresh token은 AES-GCM 암호문, `last_history_id`, `watch_expires_at`
- `mail_sender_rule`: (연결, 발신자) → 프로젝트. 발신자는 소문자 저장

## API

| 메서드 | 경로 | 설명 |
|---|---|---|
| GET | `/api/v1/mail/gmail/authorize-url` | Google 동의 화면 주소 |
| GET | `/api/v1/mail/gmail/callback` | OAuth 콜백 → `frontend-redirect-url?gmail=connected\|error&reason=` |
| GET / DELETE | `/api/v1/mail/gmail/connection` | 내 연결 조회(없으면 204) / 해제 |
| GET / POST | `/api/v1/mail/gmail/sender-rules` | 수집 발신자 목록 / 추가 `{projectId, senderEmail}` (프로젝트 CR 등록 권한 필요) |
| DELETE | `/api/v1/mail/gmail/sender-rules/{id}` | 규칙 끄기 |
| POST | `/api/v1/mail/gmail/sync?sinceDays=N` | 지금 동기화 (로컬·누락 보정). `sinceDays`(1~30)를 주면 최근 N일 재수집 — 규칙 등록 전 메일용, historyId 유지 |
| POST | `/api/v1/mail/gmail/webhook` | Pub/Sub push (OIDC 검증 실패 403, 그 외 204). push 구독 엔드포인트·audience로 등록 |

## 구성

- 웹훅은 앱 JWT 필터에서 제외 (#122). Pub/Sub이 Google OIDC 토큰을 Bearer로 보내 앱 JWT 검증이면 401이 남 → 검증은 `PubSubTokenVerifier`가 담당
- 모듈 경계: mail → `ExternalMailIntakeFacade`(changerequest), `Agent1Facade`(common.ai), `OrchestrationFacade`(run)
- `DecompositionResultHandler` → `DecompositionCompletedEvent`(function 수) → `MailDecompositionListener`(AFTER_COMMIT, `mailTaskExecutor`)
- 스케줄러: watch 갱신 매일 03:00 KST(`app.gmail.watch-renew-cron`), 보정 동기화 1시간(`app.gmail.recovery-sync-ms`)
- 증분 동기화는 규칙 등록 **이후** 메일만 본다 (지나간 메일은 `sinceDays`로 재수집)
- 동기화 중 1건이라도 실패하면 historyId를 올리지 않음 (다음 동기화에서 중복은 건너뜀). historyId 만료 시 최근 7일 재조회
- 본문: text/plain 우선, 없으면 html→text. **회신의 이전 메일 인용은 잘라서 저장** (Agent 1 중복 항목 방지)

## 설정 (`app.gmail.*`)

| 환경 변수 | 설명 |
|---|---|
| `GMAIL_ENABLED` | 기본 false (API가 `MAIL_GMAIL_NOT_CONFIGURED`) |
| `GMAIL_CLIENT_ID` / `GMAIL_CLIENT_SECRET` | 비우면 client-id는 `GOOGLE_CLIENT_ID` 사용 |
| `GMAIL_REDIRECT_URI` | 기본 `http://localhost:8080/api/v1/mail/gmail/callback` (GCP에 등록 필요) |
| `GMAIL_FRONTEND_REDIRECT_URL` | 비우면 콜백이 JSON으로 응답 |
| `GMAIL_TOKEN_KEY_BASE64` | 32바이트 (`openssl rand -base64 32`). 바꾸면 전원 재연결 |
| `GMAIL_PUBSUB_TOPIC` | 비우면 watch 없이 시작 historyId만 기록 (로컬) |
| `GMAIL_PUSH_AUDIENCE` / `GMAIL_PUSH_SERVICE_ACCOUNT` | 웹훅 OIDC 검증 |
| `GMAIL_REFRESH_TOKEN_TTL_DAYS` | Testing 상태 OAuth 앱이면 `7`. 응답 `tokenExpiresAt`으로 만료 안내. 정식 게시 후 비움 |

GCP 준비: OAuth 동의 화면에 `gmail.readonly` + 테스트 사용자, 리디렉션 URI 등록, Pub/Sub 토픽에 `gmail-api-push@system.gserviceaccount.com` Publisher 권한.

## 테스트 범위 (#111, 2026-11-23 로컬 확인)

- 확인: OAuth 연결 → 동기화·발신자 필터·`sinceDays` → CR·원문(GMAIL_AUTO) → Agent 1 분해·항목 저장 → function 0개 CLOSED → Agent 2(범위 분석)가 저장된 항목으로 판단 → 회신: 진행 중 CR 항목 덧붙이기·재분석 표시 / CLOSED CR 재개(RECEIVED)
- 제외(후순위): 오케스트레이션 실행 — `startOrchestration`이 기준선(baseline_id)을 넘기지 않아 Agent 2 단계에서 실패 (run 모듈)

## 주의

- 오케스트레이션 실행은 ai-agent `BACKEND_COORDINATION_ENABLED=true`가 필요 (false면 Run만 생성되고 `BACKEND_NOT_CONFIGURED` 503)

- 회신 맥락 분석은 ai-agent #72(`Agent1Input.thread_context·existing_items`, `Item.action·target_item_id`)와 함께 배포해야 동작한다. 먼저 배포된 backend는 첫 메일에 새 필드를 보내지 않아 이전 AI 서버와 호환
- 로컬에서 V6을 V5(#59)보다 먼저 적용했다면, V5 머지 후 첫 기동만 `SPRING_FLYWAY_OUT_OF_ORDER=true`.
- 현재 방식은 Agent 1이 분해·오케스트레이션에서 두 번 실행된다. 후속: Run의 Agent 1 결과를 `request_item`에 저장하고 `no_function_items`로 종결하는 구조로 전환.

## 토큰 만료·재연결 (#115)

- Testing 상태 앱은 refresh token이 발급 7일 뒤 만료된다. 기준은 `mail_connection.token_issued_at`(V9, 연결·재연결 시각)
- 만료(`invalid_grant`)는 `EXPIRED`, 사용자가 해제하면 `REVOKED`. 다른 구성원은 `REVOKED` 연결만 넘겨받을 수 있다
- 재연결 주소에 기존 계정을 `login_hint`로 넣는다
- 같은 Gmail을 재연결하면(직전 상태가 `REVOKED`가 아닐 때) 커밋 후 비동기로 `resync(마지막 동기화 이후 일수+1, 최대 30)`

## Gmail 초안 작성 권한 (점진적 OAuth)

- 기존 읽기 전용 인증 URL 및 메일 수집은 유지한다. 초안 기능에서만 `GET /api/v1/mail/gmail/compose/authorize-url`을 호출하여 응답의 `authorizeUrl`로 이동한다. 활성 연결에 한해 `gmail.readonly`와 `gmail.compose`를 함께 요청한다.
- 기존 callback을 재사용한다. 서명된 state에 연결 ID를 포함해 인증 목적과 대상을 검증한다. 실제 부여된 두 권한, 기존 Gmail 주소, refresh token 갱신 응답의 두 권한 및 Gmail 프로필을 확인한 후에만 토큰을 교체한다. 거절·부분 동의·검증 실패 시 기존 DB 연결을 변경하지 않으며 기존 토큰을 revoke하지 않는다.
- `GET /api/v1/mail/gmail/connection` 응답의 `canCompose`는 마지막으로 검증한 초안 권한과 연결·만료 상태를 나타낸다. V19의 `compose_granted` 기본값은 false. 일반 재연결에서는 보수적으로 false로 초기화하고 필요할 때 다시 추가 동의한다.
- 추가 동의는 `last_history_id`, `last_synced_at`, watch 및 발신자 규칙을 유지한다. 다른 refresh token을 받았을 때만 발급 시각을 갱신한다. 수집/갱신/토큰 교체는 같은 연결 행의 잠금으로 직렬화한다.
- GCP OAuth 동의 화면에 `gmail.compose` 추가 및 테스트 사용자/검증 상태를 확인해야 한다. 실제 Gmail 초안 생성·PDF 첨부·발송은 이번 변경에 포함하지 않는다. 후속 개발자는 `canCompose`를 확인하고 Gmail API의 권한 오류(403)와 토큰 만료를 별도로 처리한다.
