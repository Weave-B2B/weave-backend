# 07 영향·견적 화면 연결 변경

기존 D/E/Run/청구 모듈을 확장한다. 별도 서버·계산기·환경 변수는 추가하지 않는다.

## 저장 변경

| 마이그레이션 | 내용 | 기존 데이터 |
| --- | --- | --- |
| V10__project_margin_basis.sql | 프로젝트 예상 매출·직접원가 기준 스냅샷 | 새 테이블. 계약 매출을 자동 수정하지 않음 |
| V11__estimate_effort_rule.sql | estimate_line.effort_rule jsonb | 기존 행은 null 허용 |
| V12__estimate_billing_intent.sql | estimate_line.billable boolean | 기본 true. 기존 견적은 유상 처리 유지 |
| V13__proposal_registration_details.sql | proposal_version.registration_details jsonb | 기존 문서는 null 허용 |
| V14__project_settlement_plan.sql | 프로젝트별 정산 계획, 회차·연결 청구서·입금 확인·수정자·버전 | 새 테이블. 기존 청구서는 변경하지 않음 |

로컬 적용 전 DB 백업을 만들었다. 배포는 관련 AI/FE/BE 변경과 함께 진행해야 하며, PR을 합칠 때 최신 dev의 마이그레이션 번호와 충돌 여부를 확인한다. 이미 적용한 파일의 내용은 고치지 않는다.

## D/E API

- `POST /api/v1/estimates/reviews/{reviewId}/lines`: PM 수동 과업 추가. 대상 항목은 같은 최신 검토 버전에 속해야 한다. 기존 견적은 `expectedInputHash`를 확인하고 최초 빈 견적만 null을 허용한다. 단가표·계산은 서버가 읽는다.
- `GET /api/v1/estimates/reviews/{reviewId}/reviewers`: 활성 프로젝트 참여자 중 승인 권한을 가진 구성원.
- `POST /api/v1/estimates/proposals/{proposalId}/review-requests`: `reviewerMemberId`, `expectedContentHash`, `memo`. 최신 계산·제안 금액·등록 정보·확인자 권한 검증 후 PENDING을 저장한다. 승인·견적 라인 확정·고객 발송·외부 알림은 수행하지 않는다.
- 기존 라인 수정에 `billable`을 추가했다. 생략 시 기존 값을 유지한다. 비청구라도 공수와 내부 원가는 유지한다.
- 기존 제안 생성/수정에 `registrationDetails`(title, recipient, validUntil, deliveryImpact)를 추가했다. 문서 해시에 포함한다. 초안은 누락 입력을 저장할 수 있고 내부 확인 요청 시 필수 정보를 검사한다.
- 초안 수정의 `expectedContentHash`로 동시 수정을 검사한다. 새 `calculationSnapshotHash`는 서버의 현재 계산·공급가액과 일치할 때만 재연결한다. 전달 동결된 문서는 수정할 수 없다.
- 문서가 바뀌면 PENDING과 APPROVED를 모두 SUPERSEDED로 바꾼다.

## 계산 계약

- 공수는 0.25 MD 단위까지 받는다. 8시간/MD일 때 2시간이다. 기존 0.5 MD 입력은 그대로 유효하다.
- `LineInput.billable`은 기본 유상이다. 비청구는 원가·MD를 유지하며 인건비 청구액만 제외한다.
- `adjustments.surcharge_ratio`: 0–1. 할인 후 금액에 적용한다.
- `adjustments.vat_mode`: EXCLUSIVE / INCLUSIVE / EXEMPT. 기본 EXCLUSIVE이며, 포함 모드에서 VAT를 다시 더하지 않는다.
- `pricing.surcharge_amount`는 서버 계산 결과다. 할증이 없으면 null일 수 있다.
- 상업 조건 수정은 기존 전체 adjustments 교체 계약이다. FE는 기존 경비·별도 항목과 할인 값을 함께 유지해서 보낸다.
- 공식 단가표 입력 검증과 스냅샷/정책 해시 검증을 유지한다. 임의 단가를 공식 단가로 대체하는 경로는 추가하지 않았다.
- AI의 Line 결과 계약과 인건비 도구 어댑터도 0.25 MD·비청구 정보를 유지한다. AI 계산 공식은 추가하지 않았다.
- PM 수정은 같은 Run의 새 결과 버전으로 남기고 문서·일정 파생값을 무효화한다. 첫 Agent 3 결과가 없는 실패 상태에서는 수동 견적 저장만 허용하고 AI 완료 결과를 만들지 않는다. 총괄 재개는 실패 단계 재시도가 필요하다.

## 정산 API

기본 경로 `/api/v1/billing/projects/{projectId}`:

- `GET /settlement-plan`: 정산 회차, 버전, 기준 해시, 정산 대상 총액, 합계·차이, 청구 완료·입금 대기·청구 예정.
- `PUT /settlement-plan`: `expectedRevision`, `expectedContextHash`, 회차 목록. 변경된 기준·버전, 중복 청구서, 다른 프로젝트 청구서, 청구서와 회차 금액 불일치를 거절한다.
- `POST /settlement-plan/receipts`: 이미 발행되어 계획에 연결된 청구서의 실제 입금일과 확인 내용을 승인 권한자가 기록한다. 자금 이체는 수행하지 않는다.
- `GET /financial-changes`: E의 최종 합의 항목을 기준으로 변경 요청과 확정 금액·해당 산정 원가를 연결한다. 공유 과업을 부분적으로만 연결한 경우 원가를 임의 분배하지 않는다.

정산 대상은 확인한 유효 계약금액을 우선 사용한다. 확정 변경이 있는데 계약 금액에 이미 포함됐는지 불명확하면 다시 더하지 않고 기준값 확인을 요구한다. 회차 합계나 계약 기준이 바뀌면 청구 예정 합계를 null로 유지한다. 청구서 발행과 입금 확인은 별개다. 현재 협의 중인 견적을 정산 대상에 자동 포함하지 않는다.

## 범위·한계

- 직군별 경력 등급 단가, 검증된 유사 실적, 프로젝트 전체 실제 원가·지연 작업 집계는 현재 계약에 없다. 화면은 해당 요소를 유지하고 미구분·미연결로 표시한다.
- 원가 열람의 화면 표시 기준은 현재 승인 권한이다. 별도의 원가 열람 권한 정책 및 기존 모든 조회 API의 필드 인가는 팀의 후속 계약이 필요하다.
- E의 최신 동결 검토 버전 요구와 기존 Supervisor 승인 시 협의안/내부 승인 자동 생성은 변경하지 않는다.
- 실제 알림·메일 발송, 기존 03–06 화면의 UI 이동은 범위에 포함하지 않는다.

## 검증

금액·비청구·VAT·할증, 승인과 확인 요청 분리, 문서 해시 충돌, 실제 DB의 견적/등록 정보/정산 계획 저장, PM 수정의 Run 결과 반영, 정산 합계 불일치·중복·버전·입금 조건을 검증한다. DB 테스트는 사용자 프로젝트 DB와 분리된 PostgreSQL에서 실행한다. 프런트엔드의 `docs/impact-estimate-07-coverage.md`가 18개 Figma 화면 대응표다.

## 동반 반영 및 분리 검증 (2026-11-27)

- 백엔드 PR: https://github.com/Weave-B2B/weave-backend/pull/119
- 프론트 PR: https://github.com/Weave-B2B/weave-frontend/pull/25
- 분리된 최신 dev 기반 브랜치에서 임시 PostgreSQL 18.6 전체 테스트 723개 중 722개 통과·조건부 1개 건너뜀·실패 0개. `./gradlew bootJar` 성공. 기존 개발 DB는 변경하지 않았다.
- 현재 dev는 V9까지다. 배포 담당자에게 V10–V14의 5개 DDL 적용 순서를 함께 공유해야 한다. 이미 적용한 마이그레이션 파일은 수정하지 않는다.
- AI 공통 결과 DTO의 0.25 MD·비청구 보존 및 도구 전달 계약도 동반 반영해야 한다. 계산 공식은 계속 백엔드만 소유한다.
- 실제 Supervisor 전체 실행의 Agent 2 기준선 ID 누락과 예산의 원계약/유효 계약금액 표시 구분은 남은 과제다. 이번 PR로 모델 전체 성공까지 검증했다고 보지 않는다.
- 원본 작업 트리는 관련 변경이 겹쳐 있어 보존했다. 환경변수·운영 비밀값은 추가하거나 커밋하지 않았다.
