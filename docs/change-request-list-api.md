# 변경 요청 목록 API (#124)

## 프로젝트별 목록 `GET /api/v1/projects/{projectId}/change-requests`
기존 응답 항목에 첫 원문 출처를 추가했다 (원문 없으면 null·빈 목록).

| 필드 | 내용 |
|---|---|
| `requester`, `channel`, `receivedAt` | 첫 원문(수집 순)의 요청자·채널·수신 시각 |
| `summary` | 첫 원문의 Agent 1 요약, 분석 전 null |
| `sources[]` | `{channel, receivedAt}` 수집 순 최대 3건 (수신함 카드 하단 행) |
| `items[]` | `{requestItemId, content, pmStatus, aiLabel}` 현재 검토 버전 항목 내용과 판단 (수신함 카드 R-1~ 행), 검토 전이면 빈 목록 |
| `scopeSummary.items[]` | `{requestItemId, pmStatus, aiLabel}` 검토 버전 항목 순서. 최근 담당자 판단(`IN_SCOPE`·`OUT_OF_SCOPE`·`UNCLEAR`)과 최근 완료 AI 라벨, 없으면 null (수신함 카드 R-1~ 행) |

출처는 `RequestSourceRepository.findListSources`로 한 번에 읽는다 (요청별 상세 호출 불필요).

## 워크스페이스 전체 목록 `GET /api/v1/change-requests`
사이드바 "변경 요청" 통합 수신함용. 요청자가 참여 중인(제거되지 않은) 프로젝트의 요청만 반환.

| 파라미터 | 내용 |
|---|---|
| `projectIds` | 여러 번 지정 가능. 비우면 참여 프로젝트 전체, 권한 없는 ID는 무시 |
| `keyword` | 제목·요청번호·요청자(원문 출처) 부분 일치 |
| `progressStatus` | 진행 상태 일치 |
| `sort` | `NEWEST`(기본) / `OLDEST` — `createdAt` 기준 |
| `page`, `size` | 기본 0·20, size 최대 100 |

응답: `items[]` = `{request: (프로젝트별 목록 항목), projectName, customerName}` + 페이지 필드(`hasNext` 등).

- 인증: `ChangeRequestAuthenticationInterceptor`가 프로젝트 경로가 없는 요청은 요청자만 연결하고, 프로젝트 권한은 서비스가 거른다.
- 쿼리 실행 확인: `WEAVE_DB_TEST=true ./gradlew test --tests '*ChangeRequestListQueryPersistenceTest'`
