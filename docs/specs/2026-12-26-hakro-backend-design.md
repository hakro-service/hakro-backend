# 학로 백엔드 설계 (1/7 출시 범위)

- 날짜: 2026-12-26
- 상태: 초안 (Codex 전체 리뷰 반영, 노션 추천 규칙·와이어프레임 v4 대조 완료, §11 제안 P-1~P-8 백엔드 A 결정, 변경분 Codex 리뷰 반영 2026-12-27)
- 작성: 학로 백엔드 A
- 기준 문서(노션): 1/7 개발용 문서 4종 + 추천 규칙(2026-12-24), 기능명세서 v0.4, ERD v5.1, 개발 시작 안내(2026-12-26)
- 함께 읽을 문서: [ADR-001 기술 스택](../adr/001-tech-stack.md), [ADR-002 배포·컴포넌트·추천 실행](../adr/002-deployment-and-components.md)
- 문서 관계: 스택·배포·실행 방식의 근거와 세부는 ADR이 원본이다. 이 문서는 ADR을 요약해 링크하고, ADR에 없는 API·데이터 흐름·상세 설계를 담는다. 노션 문서와 다르면 노션의 "0. 추천 규칙 확정"이 업무 규칙의 원본이고, 이 문서는 구현 방식의 원본이다.

---

## 1. 개요와 범위

### 1.1 문제 정의

성공회대 24 개정안 본과생 대상 시간표 추천 앱의 백엔드를 백엔드 2명이 12일(2026-12-26 ~ 2027-01-06) 안에 만들어 2027-01-07 안드로이드·iOS 스토어에 제출한다. 12/30까지 프론트에 Swagger를 전달한다. 기준은 "가장 좋은 기술"이 아니라 "이 팀이 일정 안에 끝내고 적은 비용으로 운영할 수 있는 기술"이다.

### 1.2 기능 범위

| 영역 | 기능 | ID |
|---|---|---|
| 인증 | 학교 메일 OTP, 세션 30일, 개인정보 동의 | F-01 |
| 프로필 | 온보딩(학년·학부·전공·진로·시간표 기준), 설정 | F-02, F-11 |
| 이수내역 | 자가진단 `.xlsx` 업로드 → 파싱 → 교체 저장(원본 저장 안 함) | F-03 |
| 졸업요건 | 이수내역 + 졸업요건 데이터로 매번 계산(저장 안 함) | F-04 |
| 추천 | 질문 → 후보 생성 → 점수 상위 0~3개 → AI 설명 → 저장·재조회 | F-05 ~ F-10 |
| 탈퇴 | 앱 안 즉시 삭제 + 웹 삭제 요청 페이지(W01) | F-12 |
| 운영 | 기준 데이터·학기 개설표 적재(명령줄) | F-13 |

다음 범위(만들지 않음): 수강바구니, 신청 결과 확인, 알림, 친구·공유, 졸업요건 점검 화면, 채팅.

### 1.3 비기능 요구

- 추천 엔진 계산 5초 이내(AI 설명 시간은 별도).
- 개인정보: 학번·이름 원문과 원본 파일을 저장하지 않음, 탈퇴 시 전부 삭제, 전송 구간 암호화.
- 단일 서버이므로 배포·재시작 중 짧은 중단을 수용.
- 비용: 기본 인프라 월 약 $40.

### 1.4 규모 추정 (측정값 없음, 모두 가정)

| 항목 | 값 | 근거 |
|---|---|---|
| 사용자 | 2,000명 | 노션 10/04 회의 추정 |
| 학기당 추천 실행 | 6,000회 | 2,000명 × 3회 |
| 피크 | 하루 3,000회, 시간당 900회, 평균 0.25 RPS, 순간 10배 2.5 RPS | 수강신청 전날 50%, 그중 30%가 한 시간 |
| 추천 1회 CPU | 미측정, 목표 p95 ≤ 1초 | §6.2 |
| OpenAI 호출 | 학기당 약 6,000건(+재시도 없음) | 추천 1회당 1번 호출로 설명 3개 묶음 |
| 저장 | 학기당 수백 MB 미만 | 이수내역 2,000 × 50 = 10만 행, 추천 결과 6,000 × 3 × 7 = 약 13만 행 |

### 1.5 병목 축 (MECE)

| 축 | 병목 | 판단 |
|---|---|---|
| ① 처리량 | 2.5 RPS | 요청 수로는 작음. ②와 곱해서 판단 |
| ② 요청당 계산량 | 시간표 조합 탐색, 버스트형 CPU | 핵심 위험 |
| ③ 외부 지연 | OpenAI 2~5초(가정) | 핵심 위험 |
| ④ 외부 발송 한도 | SES 샌드박스·승인 지연(첫 응답 최대 96시간) | 즉시 신청 |
| ⑤ 정확성 | 졸업요건·파싱·추천 규칙 | 테스트로 보장 |
| ⑥ 메모리 | 1GB 안에 OS·에이전트·Caddy·JVM | 측정 전 |
| ⑦ 운영·비용 | 2명·12일, 단일 서버, 크레딧 수명 | 스택 선택에 가장 큰 영향 |

결론: 트래픽이 큰 시스템이 아니다. 캐시·메시지 큐·MSA는 근거가 없고, 요청 하나의 비용(②③), 메모리(⑥), 외부 의존(④)에 집중한다.

---

## 2. 기술 스택 (요약, 원본은 ADR-001)

Java 25, Spring Boot 4.2.x, Gradle 9.1+(Kotlin DSL), PostgreSQL(RDS db.t4g.micro), Spring Data JPA + 일부 JdbcClient, Flyway(`ddl-auto=validate`), springdoc-openapi, Apache POI, OpenAI 공식 Java SDK, JSpecify + NullAway(추천 도메인 패키지만), JUnit 6 + Testcontainers. 인프라: EC2 t3.micro 1대, RDS db.t4g.micro, SES. 쓰지 않는 것: Kotlin, MySQL, QueryDSL·jOOQ·MyBatis, pgvector, Redis·브로커·MSA.

비용: 서울 리전 기본 약 $37 + 관측 약 $2~3 = 약 $40/월. 부족하면 t3.small(+약 $10). 2025-07 이후 계정은 크레딧 소진 또는 6개월 후 Free plan이 종료되어 서비스가 멈춘다. 월 $40이면 $100 크레딧은 약 2.5개월(2027-03 소진 예상)이므로 **12/26 계정 설정 시 Paid plan으로 전환**한다(남은 크레딧은 유지).

---

## 3. 배포·실행·모듈·추천 실행 (요약, 원본은 ADR-002)

- 배포 구조: Caddy(TLS) → Spring JAR(127.0.0.1:8080, systemd) on EC2 공인 서브넷 + Elastic IP. RDS는 비공개, EC2 보안그룹만 허용, JDBC TLS 검증. NAT·ALB 없음.
- 배포: GitHub Actions(main, OIDC) → S3 `releases/<SHA>.jar` → 전용 SSM 문서 → 고정 배포 스크립트(flock, 해시 검증, 원자적 링크 교체, readiness·SHA·외부 smoke 확인, last-good 자동 롤백). 수강신청 기간 배포 금지.
- 실행: 힙 384MiB 시작점, SerialGC, OOM 시 종료 후 systemd 재시작(5분 5회 한도), 스왑 1GB.
- 모듈: 단일 Gradle 프로젝트의 기능 패키지 `common · catalog · student · auth · transcript · graduation · recommend · explain · account`. 다른 패키지의 엔티티·리포지토리 직접 사용 금지, ArchUnit으로 순환·접근 검사.
- 전역 잠금 순서: 학생 행 → 추천 실행 행.
- 추천 실행: 엔진은 동기(요청 안에서 끝남), AI 설명만 비동기. 엔진 동시 1개·대기열 0(바쁘면 503), AI 동시 4건·대기열 0(바쁘면 규칙 기반 설명).
- 백업: RDS 자동 백업 7일, 삭제 보호, PITR 복원 시험 1회, S3 삭제 원장으로 복원 후 재삭제.

---

## 4. API (v1)

### 4.1 공통 규칙

| 항목 | 규칙 |
|---|---|
| 경로 | `/api/v1/...` |
| 인증 | `Authorization: Bearer <token>` (DB 세션 토큰, §6.3) |
| 본인 데이터 | 전부 `/me` 아래. 경로에 학생 ID 없음. 남의 `runId`는 404 |
| 오류 형식 | RFC 9457 `ProblemDetail` + `code` + `errors[]` |
| 탈퇴한 계정 | 학생 잠금에서 학생 부재 → 401 `ACCOUNT_DELETED` |
| 입력 버전 | 아래 표의 ⬆v API는 성공 시, 추천에 영향을 주는 값이 정규화 후 **실제로 바뀌었을 때만** `STUDENT.input_version` +1(필드 목록 §4.4) |
| 학기 문구 | 서버가 계산해 내려줌 |

공통 상태 코드: 400 형식 오류, 401 인증, 404 없음·남의 것, 409 상태 충돌, 413 업로드 크기, 422 업무 규칙 위반, 429 한도 초과, 503 + `Retry-After` 서버 바쁨.

### 4.2 엔드포인트

와이어프레임 v4 §22의 논리 이름(`auth.sendOtp` 등)을 괄호로 함께 적는다. 화면 단위로 맞췄다(와이어프레임 대조, 2026-12-27).

| 영역 | 메서드·경로 (논리 이름) | 설명 |
|---|---|---|
| 상태 | `GET /health` | 인증 없음, `buildSha` 포함. `/actuator/*`는 외부 차단 |
| 인증 F-01 | `POST /auth/otp` (auth.sendOtp) | `{email, purpose: LOGIN 또는 DELETE}` → 202 `{remainingResends, resendAvailableAt}`. 허용 도메인 아님 422 `EMAIL_DOMAIN_NOT_ALLOWED`, 한도 429 `OTP_RATE_LIMITED`(`retryAfterSeconds`), 발송 실패 503 `OTP_SEND_FAILED` |
| | `POST /auth/otp/verify` (auth.verifyOtp) | `{email, code, platform}` → `{token, expiresAt, isNewUser, consentRequired, onboardingStep}`. 틀림 422 `OTP_INVALID`(`remainingAttempts`), 만료 422 `OTP_EXPIRED`, 잠금 429 `OTP_LOCKED`(`retryAfterMinutes`). 처음이면 학생 생성 |
| | `POST /auth/logout` | 204 |
| | `POST /me/consent` (student.consent) | `{version}` → 204 |
| 기준 데이터 | `GET /catalog/terms/target` (term.current) | `{term, termLabel, recommendOpen}` |
| | `GET /catalog/faculties` (master.faculties) | 학부 목록(자유전공 포함) |
| | `GET /catalog/majors` (master.majors) | 전공 목록(학부별, 컴퓨터공학·소프트웨어공학·정보통신공학 제외, 심화 가능 여부) |
| | `GET /catalog/careers?majorId=` (master.careers) | `majorId`가 있으면 전공별 진로(S07b), 없으면 학부별로 묶은 전체 진로(S05 관심 분야는 진로 목록에서 고름) |
| | `GET /catalog/micro-majors` (master.micros) | 마이크로전공 20개, 종류별 |
| | `GET /catalog/auto-assigned-courses?entryYear=` (master.autoAssignedCourses) | 신입생 1학기 자동 배정 교필 |
| | `GET /catalog/sections?courseId=&term=` (master.sections) | 과목의 분반(번호, 요일·시간, 교수) |
| | `GET /catalog/courses?term=&q=` (course.search) | 2글자 이상, 그 학기 개설 과목만. 과목명·학점·이수구분·분반 수 |
| 내 정보 F-02·F-11 | `GET /me` (student.summary 일부) | 표시 이름, 이메일, 학년·학기 문구(`gradeTermLabel`), `onboardingStep`, `onboardingTotalSteps`, 동의 버전, 마지막 업로드 시각, `uploadNeededThisTerm`, `freshmanSectionsMissing` |
| | `PUT /me/profile` (student.saveProfile) | S04: `{entryYear, admissionType: NEW/TRANSFER, curriculum24: YES/NO/UNSURE/null, grade, facultyId, displayName}`. 편입·2021 이하·24 개정안 아님 → 422 `NOT_SUPPORTED_CURRICULUM`(저장 안 함). S15e(표시 이름·학년 수정)도 같은 API. ⬆v(표시 이름만 바뀌면 올리지 않음, §4.4) |
| | `PUT /me/interests` (student.saveInterests) | S05·S11 1단계: `{careerIds[]}` 1개 이상. ⬆v |
| | `PUT /me/preference` (student.savePreference) | S06·S15a: `{order: FREE_DAY·HONEY·CONSECUTIVE의 순열, freeDays[], consecutiveMode: NONE/AVOID_4_5H/AVOID_6H}`. ⬆v |
| | `PUT /me/freshman-info` (student.saveFreshmanInfo) | S07a: `{extraExplore, extraExploreFacultyId?, fixedSections[{courseId, sectionId}]}`. 개설표가 없으면 `fixedSections`를 비워 저장 가능(홈에서 나중에 입력). ⬆v |
| | `PUT /me/majors` (student.saveMajors) | S07b·S15b: `{undecided, majorType: MAIN_MINOR/DOUBLE/ADVANCED, majors[{majorId, careerRank1Id?, careerRank2Id?}]}`. 심화는 소프트웨어융합만, 전공2는 전공1과 달라야 함. ⬆v |
| | `PUT /me/micro-majors` | S07b·S15c: `{items[{microId, status}]}`. 최대 3개(전공 마이크로 2개), 확정된 항목 변경 불가 422. ⬆v |
| | `PUT /me/leave-terms` (student.updateLeave) | S15d: `{rows[{term, kind: NORMAL/MILITARY, militaryCredit?}]}`. ⬆v |
| 이수내역 F-03·F-04 | `POST /me/transcript` (upload.parse) | multipart `.xlsx` → 교체 ⬆v. 성공 `{summary, warnings[]}`(입학년도 불일치 경고 포함). 413 / 422 / 503 |
| | `GET /me/transcript` | 학기별 이수 과목(S09 펼침) |
| | `GET /me/graduation-summary` (student.summary) | S09·S10: `{earnedCredits, requiredCredits: 130, remainingCredits, thisYearCredits(4학년은 null), unrecognizedCourses[], unrecognizedMajorLabels[]}` |
| 추천 F-05~F-10 | `GET /me/recommend/precheck` (recommend.precheck) | §4.5 |
| | `POST /me/recommend/must-courses/check` (course.checkMust) | `{courseId, sectionId?, retakeTakenCourseIds[], seasonalCourseIds[], otherMustCourses[{courseId, sectionId?}]}` 1건씩(뒤 3개는 S11에서 이미 고른 값, 판정 문맥) → `{eligible, reasons[], conflictsWithRequired[], alternatives[]}` (§11 B2) |
| | `POST /me/recommend-runs` (recommend.create) | §4.3 |
| | `POST /me/recommend-runs/cancel` | `{idempotencyKey}` → 204. S12 [취소]. 진행 중이면 CANCELLED, 차감 없음. 아직 실행이 없으면 취소 기록을 먼저 만든다(§4.3) |
| | `GET /me/recommend-runs/{runId}` (recommend.status) | §4.3 응답 |
| | `GET /me/recommend-runs/current` (recommend.current) | **현재 대상 학기의** 현재 추천(추천 1개 이상인 COMPLETED) + `createdAt`, `term`, `remainingQuota`(현재 대상 학기 기준). 없으면 404(지난 학기 추천은 반환하지 않음). AI 재호출 없음 |
| 탈퇴 F-12 | `DELETE /me` (account.delete) | 즉시 삭제 → 204 |
| | `GET /account-deletion` | W01 HTML |
| | `POST /deletion-requests/verify` | `{email, code}`(코드는 `POST /auth/otp`의 `purpose=DELETE`로 받음) → 204 삭제 완료, 계정 없음은 404 `ACCOUNT_NOT_FOUND`(메일함 소유를 증명한 뒤에만 알려 주므로 가입 여부 노출이 아님) |

F-13 적재는 HTTP API 없이 `loader` 프로필 명령줄 작업(§6.6).

### 4.3 추천 실행 API

`POST /me/recommend-runs`, 헤더 `Idempotency-Key: <UUID>`(필수, 앱이 [추천 받기]를 누를 때 생성), 본문(S11의 입력, §11 B1~B3):

```json
{
  "preference": { "order": ["FREE_DAY","HONEY","CONSECUTIVE"], "freeDays": ["FRI"], "consecutiveMode": "AVOID_4_5H" },
  "interestCareerIds": [12, 15],
  "seasonalCourseIds": [301],
  "retakeTakenCourseIds": [9001],
  "availableCredit": 19,
  "targetCredit": 18,
  "mustCourses": [{ "courseId": 45, "sectionId": null }],
  "majorCounts": [{ "majorId": 3, "count": 2 }, { "majorId": 7, "count": 1 }]
}
```

`preference`·`interestCareerIds`는 1단계에서 "그대로 적용"이면 생략(저장된 값 사용), "수정하기"면 값이 오고 이 실행에만 쓴다(설정 저장은 별도 PUT). 대상 학기는 서버가 정하므로 본문에 없다. 서버는 RUN 생성 시 대상 학기를 `RECOMMEND_RUN.target_term`에 고정하고, 완료·차감·current 교체는 학기가 바뀐 뒤에 끝나더라도 **그 학기** 기준으로 한다(12/31 23:59에 시작해 1/1에 끝난 실행은 2학기 횟수를 쓰고 2학기 current가 된다).

처리 순서(이 순서가 응답 코드를 결정한다):

1. 같은 `(student_id, key)` 실행이 있으면 아래 멱등키 계약대로 반환. 그 실행이 취소 선기록(`FAILED(CANCELLED)`이고 `request_hash IS NULL`)이면 **해시 비교보다 먼저** 200 + FAILED(CANCELLED)를 반환한다(2의 잠금 후 키 재확인도 같은 분기). **횟수·개설 여부 검사보다 먼저** 하므로 과거 결과 재조회는 막히지 않는다.
2. 학생 잠금 트랜잭션: 키 재확인 → 개설 여부(422) → 다른 RUNNING(409) → 횟수(429) → 엔진 실행기 `tryAcquire`(실패 시 503, RUN 생성 안 함) → RUN 생성 후 커밋. 같은 학생의 중복 요청은 503이 아니라 409를 받는다.
3. 계산(트랜잭션 밖) → 완료 트랜잭션 → 응답. 자리는 계산이 끝나는 finally에서 반환.

| 상황 | 응답 |
|---|---|
| 계산 완료(COMPLETED 또는 FAILED) | 200 + 실행 결과 |
| 같은 키의 RUNNING 존재 | 202 + `{runId, statusUrl}` |
| 다른 실행 진행 중 / 같은 키·다른 본문 | 409 `RUN_IN_PROGRESS` / `IDEMPOTENCY_KEY_REUSED` |
| 이번 학기 횟수 소진 | 429 `QUOTA_EXCEEDED` (일시적 요청 제한은 429 `RATE_LIMITED`로 구분) |
| 서버 바쁨 | 503 + `Retry-After: 2` (실행 레코드 생성 안 함) |
| 개설표 미등록 | 422 `TERM_NOT_OPEN` |
| 입력 검증 실패 | 422 `INVALID_RECOMMEND_INPUT` + `errors[]`(필드별, §11 B1) |

취소(S12): 앱은 `POST /me/recommend-runs/cancel {idempotencyKey}`를 보낸다. 서버는 해당 RUN이 RUNNING이면 `FAILED(CANCELLED)`로 바꾸고(학생 → RUN 잠금, 조건부 갱신), 엔진의 협력적 확인 지점에서 계산을 멈춘다. 완료 트랜잭션은 RUNNING이 아니면 저장하지 않으므로 늦게 끝난 계산도 차감되지 않는다. 이미 COMPLETED면 아무것도 바꾸지 않고 204(결과는 GET으로 확인). **그 키의 RUN이 아직 없으면**(취소가 POST보다 먼저 도착) 학생 잠금 아래에서 그 키로 `FAILED(CANCELLED)` RUN을 `request_hash=null`로 먼저 만들고 204. 뒤늦게 도착한 POST는 처리 순서 1에서 이 RUN을 찾아 본문 비교 없이 200 + FAILED(CANCELLED)를 받으며 계산·차감하지 않는다. RUN이 없다는 이유만으로 성공을 반환하지 않는다.

멱등키 계약: 같은 키·같은 본문이면 RUNNING → 202, COMPLETED·FAILED → 기존 결과 200(추가 차감·AI 재호출 없음). `request_hash`는 **앱이 보낸 요청의 동일성**만 판단한다: 키 이름 정렬, null과 생략은 같은 것으로, 생략된 `preference`·`interestCareerIds`는 저장값으로 채우지 않고 `USE_SAVED` 표시로 해시(그 사이 설정이 바뀌어도 같은 요청의 재전송은 같은 해시), 숫자 기본값(`availableCredit` 19 등)은 고정 상수라 해시 전에 적용, 집합 의미 배열(`seasonalCourseIds`, `retakeTakenCourseIds`)은 정렬·중복 제거, 순서 의미 배열(`mustCourses`: 입력 순서가 우선순위)은 순서 유지. 실제로 계산에 쓴 값(채워 넣은 저장값 포함)은 해시와 별도로 `request_snapshot`에 남긴다. `remainingQuota`는 **응답 시점** 값.

실행 결과(POST 200, GET 공통):

```json
{
  "runId": "…",
  "runStatus": "COMPLETED",
  "failReason": null,
  "stopReason": "EXHAUSTED",
  "counted": true,
  "remainingQuota": 2,
  "isStale": false,
  "staleReasons": [],
  "explanationStatus": "PENDING",
  "recommendations": [
    { "rank": 1, "totalCredit": 18, "score": 82,
      "scoreDetail": { "freeDay": 100, "honey": null, "consecutive": 70 },
      "explanation": "…",
      "warnings": [{ "type": "POSTPONED_REQUIRED", "courses": ["운영체제"], "message": "전필 운영체제은(는) 전공 수 때문에 다음 학기로 미뤘어요" }],
      "sections": [{ "sectionId": 123, "courseId": 45, "courseName": "…", "credit": 3,
                     "sectionNo": "01", "professor": "…", "room": "…",
                     "category": "전필", "courseCode": "…", "isRemote": false, "role": "REQUIRED",
                     "tags": ["REQUIRED"], "recommendedTermLabel": "2학년 2학기",
                     "times": [{ "weekday": "MON", "start": "09:00", "end": "10:15" }] }],
      "hasSaturday": false,
      "timeUnknownSections": [] }
  ],
  "blockers": [{ "type": "MUST_COURSES_CONFLICT", "message": "꼭 듣고 싶은 과목 2개가 서로 시간이 겹쳐요" }]
}
```

- `runStatus`: RUNNING | COMPLETED | FAILED. GET은 RUNNING도 200으로 반환한다(202는 POST의 같은 키 재요청에만).
- `failReason`(FAILED일 때만): SEARCH_LIMIT(제한에 걸렸고 유효 조합 없음) | INPUT_CHANGED | CANCELLED | PROCESS_RESTARTED | STALE | ENGINE_ERROR. 모두 차감 없음, 사용자가 새 키로 다시 시도 가능.
- `stopReason`(엔진이 끝났을 때): EXHAUSTED(끝까지 탐색) | NODE_LIMIT | TIME_LIMIT.
- 결과·차감 규칙: 유효 조합 1개 이상 → COMPLETED, 1회 차감, current 교체. 유효 조합 0개 + EXHAUSTED → COMPLETED(0개 + `blockers`), 차감 없음, **기존 current 유지**. 유효 조합 0개 + NODE_LIMIT/TIME_LIMIT → FAILED(SEARCH_LIMIT), 차감 없음, 기존 current 유지. 노드 상한 때문에 후보를 잘랐다면 0개여도 EXHAUSTED로 표시하지 않는다.
- `runStatus`·`explanationStatus` 허용 조합: RUNNING → null, COMPLETED(추천 ≥1) → PENDING/DONE/FALLBACK, COMPLETED(0개) → NOT_APPLICABLE, FAILED → null.
- `isStale`: 이 실행의 `input_version`·`data_version`·`target_term`이 현재 값과 다르면 true, `staleReasons`는 INPUT_CHANGED | DATA_CHANGED | TERM_CHANGED. 자동 재생성하지 않고 앱이 "다시 추천 받기"를 안내한다.
- `scoreDetail`의 계산하지 않은 항목은 null. 화면에는 점수 숫자를 보여 주지 않는다(와이어프레임 S13).
- `warnings[]`·`blockers[]`는 `type`(OpenAPI enum)과 서버가 완성한 한국어 `message`를 함께 내려 준다(와이어프레임: "문구 완성본"). warnings 종류: FRESHMAN_FREE_DAY(a), MUST_PARTIAL(b), MUST_DROPPED_BY_REQUIRED(c), POSTPONED_REQUIRED(d), REQUIRED_F_RETAKE(e). POSTPONED_REQUIRED 문구는 4학년 2학기면 "전필 ○○을(를) 이번 학기에 듣지 않으면 졸업요건을 채우지 못해요"로 바꾼다(다음 학기가 없음, 막지 않고 경고만).
- `tags[]`: GE_REQUIRED(교필) | REQUIRED(전필) | OVERDUE_REQUIRED(밀린 전필: 권장 학기가 지났는데 안 들음) | MUST(내가 고른 과목) | CAREER(진로 추천). `recommendedTermLabel`은 전공 과목만.
- `recommendations`는 0~3개.

### 4.4 프론트 전달 사항

- **와이어프레임 S12와 다른 점**: `recommend.create → runId → status 폴링`이 아니라, `POST /me/recommend-runs`가 계산을 마치고 결과를 바로 돌려준다(ADR-002 §9). 앱은 요청 중 S12를 보여 주고, 응답이 오면 S13으로 간다. 진행 문구의 "설명 쓰기" 단계는 응답 후 `explanationStatus` 조회 중에 보여 준다.
- 추천 요청 타임아웃 15초 이상(와이어프레임의 30초 안내는 유지 가능). 202를 받으면 `runStatus`가 RUNNING이 아닐 때까지 2초 간격 조회.
- S12 [취소]는 `POST /me/recommend-runs/cancel`(같은 멱등키) 후 S11로 돌아간다.
- 설정 PUT·업로드 응답의 `recommendationStale=true`면 "다시 추천 받기" 안내. 서버는 **추천에 영향을 주는 필드**(입학년도·입학 유형·교육과정·학년·학부, 관심 분야, 시간표 기준, 신입생 정보, 전공, 마이크로, 휴학, 이수내역)가 정규화 후 실제로 바뀔 때만 버전을 올린다. 표시 이름만 바꾸거나 같은 값을 다시 저장하면 올리지 않는다.
- 503은 같은 멱등키로 지터를 두고 최대 3번 자동 재시도. 응답 유실·502·연결 종료도 같은 키로 재전송해 결과 확인.
- FAILED 이후 다시 시도는 사용자가 누를 때 새 키.
- `explanationStatus=PENDING`이면 2초 간격, 최대 15초 조회. DONE/FALLBACK/NOT_APPLICABLE 또는 FAILED면 중단. 늦게 온 이전 `runId` 응답으로 화면을 덮어쓰지 않음.
- 토큰은 iOS Keychain / Android Keystore에 보관.
- **와이어프레임 S08과 다른 점**: `.xlsx`만(`.xls` 제외), 크기 상한 1MB(와이어프레임 임시값 5MB 대신). "학교에서 받은 파일이 .xls라면 엑셀에서 .xlsx로 다시 저장" 안내 추가.
- W01: 인증번호는 `POST /auth/otp`(`purpose=DELETE`)로 받는다. 계정이 없으면 인증 후 "해당 메일로 가입된 계정이 없어요"(와이어프레임과 같음).

### 4.5 precheck (S11 시작 시 1회)

`GET /me/recommend/precheck` 응답:

| 필드 | 내용 | 화면 |
|---|---|---|
| `term`, `termLabel`, `gradeTermLabel`, `recommendOpen` | 대상 학기와 문구 | 공통 |
| `inputVersion`, `dataVersion` | 응답 시점 버전(최종 POST와 비교하지는 않음, 디버깅용) | — |
| `priorities` | 저장된 중요 순서·공강 요일·연강 기준·전공별 진로·마이크로 | 1단계 요약 카드 |
| `interestCareerIds`, `needInterestReconfirm` | 1학년이면 true | 1단계 |
| `seasonalHint` | 사회봉사 표시 여부(2학년 1학기부터) | 2단계 |
| `retakeCandidates[]` | `{takenCourseId, courseName, term, grade}` C+ 이하, F 제외 | 3단계 |
| `requiredFWarnings[]` | 교필·전필 F 과목과 완성 문구 | 3단계 |
| `credit` | `{availableDefault: 19, availableMax: 22, targetDefault: 19, recommendedTarget: 19, minThisTerm?}`. `minThisTerm` = 2학기는 34 − 1학기 취득, 1학기·4학년은 null | 4단계 |
| `mustCourseMax` | 8(설정값) | 5단계 |
| `majorStep` | 2학년 이상이고 전공 확정일 때만: `majors[{majorId, name, type, defaultCount, availableRequired[{courseId, name, recommendedTermLabel}]}]`(권장 학기가 오래된 순), `perMajorMin: 0`, `perMajorMax: 6`, `totalMin`(4학년 2학기 0, 그 외 1), `totalMax: 6` | 6단계 |
| `socialServiceNotice` | 사회봉사 안내 문구 | 6단계 |
| `quota` | `{limit, used, remaining}` | 홈·S13 |

6단계 전필 안내 카드의 "n개 중 m개를 우선 반영 예정, k개는 다음 학기"는 `availableRequired`(정렬됨)의 앞 `count`개를 우선 검토 대상으로 보는 규칙으로 앱이 문구를 만든다(서버가 정렬과 대상 목록을 계산하고, 앱은 개수만 자른다). 그 과목끼리 시간이 겹치거나 목표 학점을 넘으면 실제로는 덜 들어갈 수 있으므로 "예정"으로만 안내하고, 최종 결정은 엔진이 다시 계산해 결과의 POSTPONED_REQUIRED 경고로 확정한다.

---

## 5. 데이터 흐름과 계약

### 5.1 호출 구조

모듈 사이는 같은 JVM 안의 Java 메서드 호출이다. 필요한 쪽이 아래 모듈을 호출하고 반환값으로 계약 record를 받는다. 의존(호출)은 `recommend → graduation → transcript`, 데이터는 반환값으로 그 반대 방향으로 올라온다. 아래 모듈은 호출자를 모르므로 `graduation.calculate()`를 추천과 `GET /me/graduation-summary`가 함께 쓴다.

```
RecommendRunService (recommend)
 ├ studentService.lockAndSnapshot(studentId)   → StudentSnapshot
 ├ graduationService.calculate(...)            → GraduationStatus ②
 │    └ transcriptService.get(studentId)       → Transcript ①
 ├ catalog.termSnapshot(term)                  → 학기 개설표(메모리)
 └ (트랜잭션 밖) 엔진: 탐색 + Scorer           → Recommendations ④
      └ 커밋 후 ExplanationGenerator(포트, explain이 구현)
```

### 5.2 로그인 (F-01)

1. `POST /auth/otp`: 이메일 정규화(§6.3) → 도메인 확인 → [트랜잭션] 발급 제한 행(`OTP_RATE`) 잠금 → 한도 확인 → **발송 횟수를 먼저 예약(+1)** → 코드 생성, `HMAC-SHA256(서버 비밀값, 코드)`로 challenge(`AUTH_OTP`) 교체 저장, 만료 5분 → 커밋 → SES 발송. SES가 명확히 실패하면 예약을 되돌리고 503, 타임아웃처럼 결과가 불명확하면 예약을 유지(남용 방지 우선) → 202.
2. `POST /auth/otp/verify`는 **두 트랜잭션으로 나눈다**(OTP → 학생 역순 잠금으로 인한 교착 방지).
   - 트랜잭션 A: challenge 행 잠금 → 만료·잠금 확인 → 시도 +1 → 상수 시간 비교 → 맞으면 challenge 삭제 → 커밋. 틀리면 시도 증가만 커밋. 여기서는 학생 행을 잠그지 않는다.
   - 트랜잭션 B: 학생 조회, 없으면 생성(이메일 유니크 충돌 시 재조회) → 학생 잠금 → 세션 발급.
   - B가 실패하면 코드는 이미 소비됐으므로 앱은 "인증번호 다시 받기"로 안내한다(드문 경우로 수용).
   - 탈퇴는 학생 잠금 → 세션 삭제 → 학생 삭제 → 같은 이메일의 challenge·발급 제한 행 삭제 순서이며, 트랜잭션 A와 같은 행을 반대 순서로 잡지 않는다(A는 학생을 잠그지 않음).

### 5.3 온보딩 단계 (F-02)

`onboardingStep`은 저장하지 않고 원본 데이터에서 계산한다. 학년 자동 올림, 매 학기 업로드처럼 시간이 지나면 상태가 바뀌는 규칙이 있어 저장 값은 어긋나기 때문이다. 1학년의 관심 분야 매 학기 재확인은 온보딩이 아니라 S11 1단계에서 한다(와이어프레임 v4).

판정 순서(와이어프레임 S00과 같은 순서): CONSENT(동의 없음) → PROFILE(학년·학부 없음) → INTERESTS(1학년인데 관심 분야 없음, S05) → PREFERENCE(시간표 기준 없음, S06) → FRESHMAN_INFO(1학년 1학기 신입생인데 S07a 미입력) → MAJORS(2학년 이상인데 전공도 "미확정" 표시도 없음, S07b) → TRANSCRIPT(업로드가 필요한데 성공한 `UPLOAD`가 하나도 없음, S08. 이수 과목 0건인 유효 파일도 업로드 성공으로 본다) → DONE.

- 업로드가 필요 없는 학생: 1학년 1학기 신입생(입학년도 = 대상 학기의 연도이고 대상 학기가 1학기)만.
- 학기가 바뀌었는데 이번 대상 학기용 업로드(`UPLOAD.target_term`)가 없으면 온보딩을 막지 않고 홈에 `uploadNeededThisTerm=true`로 알린다.
- 신입생이 개설표 없이 S07a를 넘겼으면 `freshmanSectionsMissing=true`로 홈에서 입력을 안내한다.
- `onboardingTotalSteps`는 학생 유형에 따라 서버가 계산(신입생은 업로드가 없어 하나 적음).
- 순수 함수로 구현하고 학기·학년 경계 사례를 단위 테스트한다.

### 5.4 업로드 (F-03)

상한 수치(이 문서가 원본, ADR-002는 이 절을 링크): 파일 1 MiB(1,048,576바이트), 요청 전체 1.1 MiB(1,153,434바이트), multipart part는 파일 1개만, 시트 1개(2개 이상이면 422), 행 1,000, 열 30, 압축 해제 합계 5 MiB, ZIP 항목 수 100.

1. Caddy: 이 경로에 `request_body { max_size 1.1MiB }`(크기 제한)와 `reverse_proxy`의 `request_buffers 1.1MiB`(앱에 넘기기 전에 본문을 다 받음)를 함께 둔다. 느린 업로드는 Caddy 서버 `read_body` 타임아웃 30초로 끊는다. Caddy 버퍼 메모리는 동시 업로드 수 × 1.1 MiB이며, IP당 요청 제한으로 상한을 둔다(관측 대상).
2. 서블릿 필터(멀티파트 해석 전): 인증 → `Content-Length` > 1.1 MiB면 413(헤더가 없으면 Caddy 제한에 의존) → 업로드 자리 `tryAcquire`(동시 1개, 실패 시 503).
3. multipart: `max-file-size=1MB`, `max-request-size=1.1MB`, `file-size-threshold=1.1MB`(메모리에서만 처리, 임시 파일 없음).
4. 형식: 확장자 `.xlsx` + 앞 바이트 `PK`. 아니면 422 `TRANSCRIPT_UNSUPPORTED_FORMAT`.
5. **사전 압축 해제 검사**: POI로 열기 전에 `ZipInputStream`으로 항목을 순회하며 실제로 풀린 바이트를 누적하고, 합계 5 MiB 또는 항목 100개를 넘는 순간 중단하고 422. (`ZipSecureFile`의 항목별 제한은 합계를 막지 않으므로 이 단계가 필요하다.) 이어서 POI `ZipSecureFile`도 최소 압축률 0.01·항목 최대 5 MiB로 설정한다.
6. usermodel 로드. 로드 자체는 타이머로 중단할 수 없으므로 5번의 크기 상한으로 비용을 묶는다(최악 힙 약 50MB, 가정, ⑥ 테스트로 확인). 시간 예산 3초는 파싱 시작부터 재고 행 처리 루프에서 확인한다.
7. 로드 후: 시트 수, 행·열 상한 확인.
8. 헤더 확인(년도·학기·과목코드·과목명·이수구분·학점·등급·전공소속). 등급 열 없음 422 `TRANSCRIPT_NOT_GRADE_REPORT`. 이름·학번 열은 읽지 않음.
9. 행 처리: 합계 행은 검증용으로 분리, 과목명 공백 제거, "(심화전공)" 접두어 제거, "평생교육과정" → 교선, 휴학 학기 누락은 정상.
10. 과목 매칭: 과목코드 → COURSE_CODE → COURSE, 없으면 정규화 이름 → COURSE, 둘 다 없으면 `course_id=null`(학점만 인정). 과목 동일성 판정은 정규화 이름 기준(팀 확인 필요, §9).
11. 검증: 이수 학점 합계 = 합계 행, 아니면 422 `TRANSCRIPT_TOTAL_MISMATCH`. 행 오류는 행 번호·열 이름으로 최대 20건. 입학년도는 가장 이른 이수 학기와 비교해 다르면 경고만.
12. 트랜잭션: 학생 잠금 → 새 이수내역을 정규화한 비교값(학기·과목·학점·등급·이수구분·전공소속, 행 순서 무관)과 기존 값을 비교 → 기존 UPLOAD·TAKEN_COURSE 삭제 → 저장 → **비교값이 다를 때만** `input_version` +1(업로드 시각·행 ID는 비교에서 제외. `UPLOAD.target_term`은 매번 갱신해 `uploadNeededThisTerm`을 끔). 원본 바이트 폐기.

파싱 경로 재검토: 실제 파일이 1MB를 넘거나 측정 파싱 힙이 50MB를 넘으면 SAX로 전환.

### 5.5 졸업요건 (F-04)

이수내역 + 학생(입학년도·전공·마이크로) + GRAD_RULE·GE_REQUIRED·GE_SEED_RULE(메모리) → `GraduationCalculator`(순수 함수, DB 접근 없음, 저장 안 함) → `GraduationStatus`.

### 5.6 계약 4개

계약마다 소유 패키지가 Java record + 예시 fixture(JSON) + fixture 테스트를 저장소에 두고 변경을 승인한다. 변경 시 소비자 fixture 테스트도 통과해야 한다.

**① Transcript (transcript 소유, transcript → graduation)**

| 필드 | 타입 | 규칙 |
|---|---|---|
| `term` | `"2025-1"` / `"2025-S"`(계절) | |
| `code` | String | 파일 원문 |
| `courseId` | Long, null 가능 | 매칭 실패 시 null |
| `normName` | String | 동일성 기준 |
| `credit` | int | 디지털콘텐츠 인턴십 0 |
| `grade` | enum `A_PLUS … F, P` | P 학점만 인정·평점 제외, F 미이수 |
| `category` | enum 교필/교선/전탐/전필/전선 | 평생교육과정 → 교선 |
| `majorLabel` | String, null 가능 | 알 수 없는 표기는 저장만, 전공 판정 제외 |

정렬: 학기 → 원본 행 순서. 채플은 같은 코드 반복도 중복 제거 안 함.

**② GraduationStatus (graduation 소유, graduation → recommend)**

`completedCourseIds`(F 제외, 이름 같으면 같은 과목), `remainingRequired[]`(courseId, 종류, 전공, 권장 학기: sealed `Scheduled(termIndex)` / `Unscheduled`, `earliestTermIndex`), `creditGaps`(교양·전탐·전공별, 전공 유형별 따로), `retakeCandidates[]`(C+ 이하, 교필·전필 F 여부), `totalEarned`, `totalRemaining`, `ruleVersion`.

**③ Candidate (recommend 소유, recommend 내부: 탐색 → Scorer)**

`sections[]`(sectionId, courseId, 과목명, role FIXED/REQUIRED/MUST/SCORED, 요일·시작·끝(분), 태그 SEED 영역·진로·꿀교양), `totalCredit`, `warnings[]`(POSTPONED_REQUIRED, MUST_DROPPED, MUST_PARTIAL). 탐색 결과 요약: `exhaustive`, `blockers[]`.

점수는 탐색 중에도 필요하므로(§6.2) 다음 인터페이스로 분리한다. 점수 담당은 이것만 구현한다.

```java
interface Scorer {
    ScoreDetail score(Candidate full);
    double upperBound(PartialCandidate partial);
}
```

**④ Recommendations (recommend 소유, recommend → explain 포트)**

`recommendations[0..3]`(rank, candidate, score, scoreDetail 0~100·미계산 null). 동점 처리: 점수 내림차순 → 총 학점이 목표 학점에 가까운 순 → 분반 ID 사전순(같은 입력이면 항상 같은 순서). 에타 평점은 (과목, 교수) 단위 하나만 둔다. 꿀교양 점수는 교선 분반의 이 평점을 쓰고(§11 B6), 같은 과목 분반을 탐색하는 **순서**에서도 평점 높은 분반을 먼저 시도한다(추천 규칙 확정 6장). 설명 포트 `ExplanationGenerator`의 `ExplanationRequest`/`ExplanationResult`는 포트 소유 패키지인 recommend가 소유한다. AI에는 과목명·학점·점수 항목·경고만 보내고 이메일·이수내역 원문은 보내지 않는다.

---

## 6. 상세 설계

### 6.1 앱 심사용 로그인

문제: 애플(App Review 2.1)·구글(앱 액세스)은 심사자가 로그인해 핵심 기능을 확인할 수 있어야 하는데, 학로는 학교 메일 OTP로만 로그인한다. 또한 1/7 제출 시점에는 2027-1 개설표가 없어(2월 공개) 일반 사용자는 추천을 받을 수 없다(`TERM_NOT_OPEN`). 심사자가 추천을 확인하지 못하면 반려될 수 있다.

결정: 심사용 이메일 허용 목록 + 고정 코드 + 데모 학기.

- 설정(Parameter Store): `review.enabled`, `review.accounts[].email`(우리 도메인 주소, 학교 도메인 아님, 애플·구글용 각 1개), `review.code`(SecureString 6자리, 제출마다 교체), `review.demoTerm`(예: 2026-2, 이미 적재된 학기).
- `/auth/otp`: 심사용 이메일이면 메일을 보내지 않고 202. 도메인 검사 예외는 이 주소만. `/deletion-requests/otp`도 같다.
- `/auth/otp/verify`·`/deletion-requests/verify`: 고정 코드와 상수 시간 비교. 잠금은 15분.
- 시드: 로그인 시 학생 데이터가 없으면 가상 학생 1명(프로필·시간표 기준·이수내역)을 "없으면 넣기"로 적재. 탈퇴를 시험한 뒤 다시 로그인해도 같은 상태로 돌아온다.
- 데모 학기: `is_review=true` 학생은 추천 대상 학기를 `review.demoTerm`으로 계산하고 추천 횟수 제한을 적용하지 않는다. 일반 사용자 경로는 바뀌지 않는다.
- `STUDENT.is_review=true`로 통계에서 제외. 감사 로그는 매번, 팀 메일 알림은 하루 첫 로그인과 잠금 발생 시에만. 업데이트 심사를 위해 계속 켜 둔다(ADR-002 §11의 "심사 후 끄기" 제안을 대체).
- 심사 메모: 계정·코드, 예시 데이터와 데모 학기 안내, 탈퇴 후 재로그인 시 데이터 재생성 안내.

버린 대안: 팀원 실제 학교 메일 제공(메일함 접근 불가·실존 계정), 관리 메일함 비밀번호 제공(외부 전달 위험), 심사 기간 OTP 해제(전체 백도어).

### 6.2 추천 엔진 탐색 전략과 CPU 예산

문제: 추천 1회 CPU 시간이 5초 목표와 단일 서버 수용량을 결정한다. 세부 점수식은 엔진 담당이 정해지면 별도 스펙(§11 업무 결정표 참고).

탐색 공간(가정): 학기 분반 약 1,200개, 학생별 후보 과목 30~60개, 과목당 분반 평균 1.5개, 점수로 고르는 자리 3~5개 → 115만~4,100만 조합. 전부 나열하면 최악 5초 초과.

결정:

1. 시간 표현: **월~토 6일**(와이어프레임 S13: 토요일 수업이 있으면 토 열 추가) × 15분 칸(9~22시) = 312칸 → `long` 5개 비트마스크, 구간은 `[start, end)`. **적재(F-13) 때 모든 분반 시간이 이 격자 안에 있고 15분 단위에 맞는지 검사**하고, 벗어나면 적재를 실패시킨다(격자 밖 수업이 실제로 있으면 격자를 넓히거나 분 단위 구간 비교로 바꾼다). 원격 수업도 시간이 있으면 충돌 검사에 포함한다. 시간 미정 과목은 노션 규칙대로 충돌 검사에서 빼고 `timeUnknownSections`와 경고로 표시한다.
2. 탐색: 고정 분반·전필·교필 → 꼭 듣고 싶은 과목(입력 순) → 재수강 선택 과목 → 점수로 고르는 후보(진로·관심 → SEED → 나머지) 순으로 정렬한 DFS.
   - **우선순위는 탐색 순서가 아니라 유효 조건이며, 두 단계로 판정한다.**
     - ① 우선 과목 확정: 우선 과목(전공 수 한도 안에서 이번 학기 넣을 전필·교필 → 꼭 듣고 싶은 과목(입력 순) → 재수강 선택 과목)을 순서대로 하나씩 보며, `이미 확정한 과목 + 이 과목`을 모두 포함하는 **유효한 완성 시간표가 하나라도 있으면** 확정하고 없으면 뺀다. "유효"는 분반 재선택, 뒤 순위 과목 제외, 학점 범위, 전공 수, 시간 충돌을 모두 적용한 것이다. 존재 확인은 첫 해를 찾으면 멈추는 DFS. 결과는 사전식 최선(앞 순위 과목 하나를 넣기 위해 뒤 순위 과목은 몇 개든 포기)이다.
     - ② 점수 탐색: 확정한 과목을 모두 포함하는 조합 가운데 점수 상위 3개. 힙·COMPLETED·차감은 ②를 통과한 조합만 대상이다.
     - 경고 근거: ①에서 "유효한 시간표가 없음"이 **탐색을 끝까지 해서 증명된** 과목만 MUST_PARTIAL·MUST_DROPPED_BY_REQUIRED 경고의 근거가 된다. ① 도중 노드 상한·시간 마감에 걸려 판정하지 못하면 FAILED(SEARCH_LIMIT), 차감 없음(근거 없는 경고·차감 방지).
     - 비용: 노드 상한은 ①과 ②가 합쳐서 쓴다. 우선 과목은 많아야 꼭 듣고 싶은 과목 8 + 재수강·전필 몇 개라 존재 확인은 수십 회 이내(가정, ③ 가상 학생 테스트로 측정).
     - 버린 대안: 한 번의 DFS에서 우선순위 벡터를 사전식으로 비교 → 가지치기와 힙 비교가 얽혀 구현·검증이 어렵다.
   - **P0 가지치기는 확실한 제약만**: 학점 상한 초과, 시간 충돌, 남은 자리로 최소 학점을 채울 수 없음. 학점 범위는 `minCredit = max(1, 목표 − 2)` ~ 목표이고, 가지치기와 최종 검증이 같은 함수를 쓴다. 빈 조합과 0학점 과목만 있는 조합은 무효.
   - 점수 상한 가지치기는 **P1**. 점수식이 확정되고 상한이 증명된 항목만 쓴다. 쓸 때도 `상한 < 현재 3등`일 때만 자른다(같으면 동점 처리 기준으로 더 좋은 후보일 수 있음).
   - 상위 3개는 크기 3 힙, 비교는 점수 → 동점 처리 기준(§5.6 ④) 전체. 신입생(1학년 1학기)은 **분반 다양성** 선정을 쓴다(노션 "점수 계산 상세 설명" 3장): 이유는 인기 분반이 마감되면 3개 안이 같이 실패하지 않게 하기 위함.
     - 선택 가능 과목 = 자동 배정 과목(채플·대학생활세미나 등)과 이번 학기 분반이 1개뿐인 과목을 뺀 과목.
     - `diff(X, Y)` = X의 선택 가능 과목 중 Y에서 같은 분반을 쓰지 않는 과목 수(Y에 그 과목이 없어도 셈).
     - 탐색 ②는 신입생일 때 크기 3 힙 대신 점수 상위 `recommend.diversity.poolSize`(가정 200)개 풀을 유지한다. 1등 = 풀 최고점. 2등 = 1등과 `diff ≥ k`인 것 중 최고점, 3등 = 1·2등 모두와 `diff ≥ k`인 것 중 최고점. 없으면 k를 1씩 줄여 다시 찾고, k=1에서도 없으면 분반 ID 집합이 같은 결과만 제외한다. `k` = `recommend.diversity.minDiff`(가정 2).
     - 풀 밖의 조합은 보지 않으므로 근사이며, 결정성은 풀 정렬이 동점 처리 기준을 따르므로 유지된다.
3. 탐색 상한: **노드 수 상한(예: 200만, 측정 후 조정)이 기본**, 시간 마감 5초는 안전장치(1,024 노드마다 확인). `stopReason`은 EXHAUSTED / NODE_LIMIT / TIME_LIMIT. 후보 과목을 상위 N개로 잘라 탐색했다면 EXHAUSTED가 아니라 NODE_LIMIT로 본다. 결과·차감은 §4.3 규칙을 따른다. **결정성은 같은 입력·같은 데이터·엔진 버전이고 시간 안전장치가 발동하지 않은 실행에 대해서만 보장**한다.
4. 노드마다 객체를 만들지 않고 배열·비트마스크 재사용. 학기 스냅샷 약 240KB.

CPU 예산(t3.micro: 시간당 12크레딧 적립, 최대 288. 아래는 엔진만의 소비이며 다른 API·GC·에이전트 소비는 별도):

| 추천 1회 CPU | 피크 시간 사용 | 크레딧 | 동시 1개 처리 용량 |
|---|---|---|---|
| 0.5초 | 7.5 vCPU·분 | 적립보다 적음 | 2건/초 |
| 1초 | 15 vCPU·분 | 시간당 3 소진 | 1건/초 |
| 3초 | 45 vCPU·분 | 약 9시간 버팀 | 0.33건/초 |

크레딧은 1회 3초까지 병목이 아니고, 병목은 동시 실행 수의 처리 용량이다. CPU 시간과 실제 경과 시간(wall-clock)은 따로 잰다. t3.small은 메모리·기준 CPU 여유를 늘리지만 탐색 1회의 속도를 높이지는 않는다.

측정(12/31, 실제 t3.micro): 가상 학생 50명 × 2026-2 개설표로 노드 수·CPU 시간·경과 시간·`stopReason` 기록, 노드 상한 결정.

| 결과 | 대응 |
|---|---|
| p95 ≤ 1초 | 동시 1개 유지. 혼합 부하에서 성공률·다른 API 지연·메모리 기준을 모두 통과할 때만 동시 2개로(§8.3 단계 1과 같은 조건) |
| 1~3초 | 동시 1개, 후보 우선순위·제약 가지치기 개선 |
| 3초 초과 | 후보를 진로·관심 상위 N개로 축소(NODE_LIMIT 표시) |

버린 대안: 전부 나열(최악 4,100만), 탐욕법만(조합 전체 점수를 놓침, 정렬 휴리스틱으로만 사용), ILP 솔버(학습 비용, 상위 3개·다양성 조건 처리 번거로움).

### 6.3 인증·OTP 보안

이메일 정규화: 앞뒤 공백 제거(내부 공백이 있으면 형식 오류), 소문자, 허용 도메인 정확 일치. 로컬 부분 `+태그` 제거는 학교 Office 365에서 플러스 주소가 같은 메일함으로 배달되는지 **실제로 확인한 뒤** 적용한다(확인 전에는 `+`가 들어간 주소를 형식 오류로 거부). 정규화 값이 `STUDENT.email` 유니크 키이며 W01에도 같은 규칙.

OTP challenge(`AUTH_OTP`, 일회성, 사용·만료 시 삭제):

| 항목 | 값(임시값은 설정값) |
|---|---|
| 코드 | 6자리, `SecureRandom` |
| 저장 | HMAC-SHA256(서버 비밀값, 코드) |
| 유효 | 5분 |
| 유효 코드 | `(email, purpose)`당 1개, 새 발급 시 이전 무효 |
| 용도 | LOGIN / DELETE |
| 틀린 횟수 | 코드당 5번 → 그 메일 15분 잠금(`OTP_RATE.locked_until`) |
| 비교 | 상수 시간 |

발급 제한 상태(`OTP_RATE`, challenge와 수명 분리, 이메일 기준):

- 메일당 60초 간격, 시간당 5회(LOGIN·DELETE 합산), 잠금 중에는 재발급도 거부(잠금은 재발급으로 초기화되지 않음). 마지막 사용 후 24시간이 지나면 정리 작업이 삭제.
- IP당 시간당 20회(메모리, 재시작 시 초기화 수용). 실제 클라이언트 IP는 Caddy(127.0.0.1)가 보낸 `X-Forwarded-For`만 신뢰.
- 서버 전체 하루 3,000통(`OTP_DAILY_COUNTER`, 도달 시 알림).
- 발송 횟수는 SES 호출 전에 예약하고, 명확한 실패만 되돌린다(§5.2).
- `/auth/otp`·`/deletion-requests/otp`는 가입 여부와 무관하게 같은 응답.

세션: 256비트 랜덤 base64url, SHA-256 해시 저장, 발급 후 30일 고정. **만료는 매 요청 검사**(정리 배치와 무관). `last_used_at`은 하루 1번 갱신, 학생당 최대 5개(초과 시 가장 오래된 것 삭제), 로그아웃은 현재 세션만, 탈퇴는 전부.

동의: `/me`가 `consent.current`·`consent.required` 버전을 반환. 필수 버전보다 낮으면 `GET /me`, `POST /me/consent`, `POST /auth/logout`, `DELETE /me`만 허용하고 나머지는 403 `CONSENT_REQUIRED`.

기타: CSRF 비활성(쿠키 없음), CORS 허용 안 함, 코드·토큰·이메일은 로그에 남기지 않음(식별은 `student_id`).

### 6.4 업로드 제한

§5.4에 통합(수치의 원본). 테스트는 §6.7.

### 6.5 ERD v5.2 (v5.1 대비)

공통: 시간은 `timestamptz`(UTC), 학기 전환일 계산은 Asia/Seoul 기준. `student_id`는 UUID, 나머지 `bigint` identity. 학생 소유 테이블은 `student_id`에 직접 또는 상위 테이블을 거쳐 `ON DELETE CASCADE`. **예외**: 이메일 기준인 `AUTH_OTP`·`OTP_RATE`는 학생과 FK가 없으므로 탈퇴 트랜잭션에서 명시적으로 삭제하고, S3 삭제 원장은 DB 밖이다.

| 테이블 | 변경 |
|---|---|
| STUDENT | `email` 정규화·유니크, `input_version int NOT NULL DEFAULT 0`, `is_review boolean NOT NULL DEFAULT false`, `grade_term`(학년의 기준 학기, v5.1 12-24 변경), `major_undecided boolean`, `extra_explore boolean`, `extra_explore_faculty_id`. (`interests_confirmed_term`은 두지 않음: 1학년 재확인은 S11에서 함) |
| ETA_RATING(신규) | `course_id`, `professor`, `rating numeric(2,1)`(0~5), `term_updated`. 엑셀 v6 "에타평점_최신"에서 적재, 유니크 `(course_id, professor)`. 원본 0.00은 평점 없음이라 행을 만들지 않는다. 점수식은 §11 B6 |
| AUTH_OTP | challenge 전용: `email`, `purpose`, `code_hash`(HMAC), `expires_at`, `attempts`. 유니크 `(email, purpose)` |
| OTP_RATE(신규) | `email PK`, `window_started_at`, `send_count`, `last_sent_at`, `locked_until`, `updated_at` |
| OTP_DAILY_COUNTER(신규) | `day date PK`, `sent_count` |
| AUTH_SESSION | `refresh_token_hash` → `token_hash`(유니크), `last_used_at` |
| UPLOAD | `target_term` 추가(어느 추천 학기에 유효한 업로드인지) |
| TAKEN_COURSE | `course_id` null 허용, `raw_name`, `norm_name`, `row_no` |
| TERM | `data_version int`(적재마다 +1) |
| SECTION | 적재는 `(term, code, section_no)`로 **갱신(upsert)하고 ID를 유지**, 개설표에서 사라진 분반은 `active=false`(삭제하지 않음 → 과거 추천의 FK가 깨지지 않음) |
| RECOMMEND_RUN | `idempotency_key uuid NOT NULL`, `target_term NOT NULL`(시작 시 고정), `request_hash`(null은 취소 선기록만, 체크 `request_hash IS NOT NULL OR fail_reason IS NOT DISTINCT FROM 'CANCELLED'`(두 값이 모두 null이면 일반 `=`는 UNKNOWN이라 CHECK를 통과하므로 이 형태를 쓴다)), `input_version`, `data_version`, `engine_version`, `started_at`, `completed_at`, `fail_reason`(CANCELLED 포함), `stop_reason`, `counted boolean NOT NULL DEFAULT false`, `explanation_status`, `request_snapshot jsonb`(정규화된 요청). 유니크 `(student_id, idempotency_key)`. 부분 유니크 `(student_id) WHERE status='RUNNING'`, `(student_id, target_term) WHERE is_current`. 체크: `NOT counted OR status='COMPLETED'`, `NOT is_current OR status='COMPLETED'`, `(status='FAILED') = (fail_reason IS NOT NULL)`. 인덱스 `(student_id, target_term) WHERE counted`. 추천 0개는 `counted=false`·`is_current=false`로 애플리케이션이 저장하고 통합 테스트로 확인 |
| RECOMMENDATION | 유니크 `(run_id, rank)`, 체크 `rank BETWEEN 1 AND 3`. `warnings jsonb`, `score_detail jsonb`, `has_saturday`, `time_unknown_sections jsonb`도 실행 당시 값으로 저장. `ai_explanation`에 규칙 기반 문장을 먼저 저장하고 DONE 시 교체 |
| RECOMMEND_ITEM | 유니크 `(recommendation_id, section_id)`. 표시용 스냅샷 `course_name`, `course_code`, `section_no`, `credit`, `category`, `is_remote`, `professor`, `room`, `times jsonb`, `role`, `tags jsonb`, `recommended_term_label` 추가. 응답(§4.3 `sections[]`)의 모든 필드를 실행 당시 값으로 보여 주고 현재 기준 데이터에서 다시 계산하지 않는다 |

만들지 않음: DELETION_REQUEST(인증 즉시 삭제라 접수 상태 불필요, 탈퇴자 이메일이 남음 → S3 원장으로 대체), 온보딩 단계 컬럼, 졸업요건 결과.

전체 DDL은 V1 마이그레이션 하나로 작성하고 **12/27 계약 확정 때 저장소에 함께 올린다**(이 표는 변경 요약이며 DDL이 원본). ADR-002의 파괴적 변경 금지는 첫 운영 배포 이후 적용.

### 6.6 운영: 종료·정리·적재·관측·탈퇴·보존·인프라

종료(SIGTERM, ADR-002도 이 값으로 통일): ① 종료 표시(새 추천·업로드 503, readiness DOWN) → ② HTTP graceful `spring.lifecycle.timeout-per-shutdown-phase=10s` → ③ 추천 실행기 2초 → ④ AI 실행기(새 작업 FALLBACK, 진행 중 3초 후 강제 종료) → ⑤ DB 풀 1초. 예상 합계 약 16초이며 실제 값은 ⑧ 훈련에서 잰다. `TimeoutStopSec=30s`. Caddy `lb_try_duration 15s`로 재시작 중 연결을 재시도(앱에 전달되지 않은 요청만이므로 중복 처리 없음), 실패 시 `handle_errors`로 503 + `Retry-After` JSON.

정리: 기동 시(`ApplicationRunner`, readiness 전) RUNNING → FAILED(PROCESS_RESTARTED), PENDING → FALLBACK. 주기(`@Scheduled`, loader 프로필 제외): 10초마다 60초 넘은 RUNNING → FAILED(STALE)(한 건씩 학생 → 실행 잠금, 조건부 갱신), 완료 30초 넘은 PENDING → FALLBACK. 1시간마다 만료 challenge, 1일마다 만료 세션·24시간 지난 `OTP_RATE`·30일 지난 카운터 삭제. 정상 엔진 예외는 즉시 FAILED(ENGINE_ERROR).

적재(F-13): flock → 앱 정지 → `loader` 프로필 비웹 JVM(힙 384MiB, 작은 풀) → 학기 단위 한 트랜잭션 upsert·비활성화·형식 검사(시간 격자 포함)·변경 목록 → `TERM.data_version` +1 → 검증 후 `is_recommend_open` → 앱 시작·스냅샷 생성. 원본 엑셀은 버전을 붙여 비공개 S3(`reference/`)에 loader가 업로드.

AI 설명 검증: 응답을 구조화된 형식(추천 rank별 1개 문장)으로 받고, 개수·rank 일치, 길이 상한, 응답에 언급된 과목명이 해당 추천안에 있는지 확인한다. 하나라도 어긋나면 FALLBACK. AI는 점수·분반·경고를 바꿀 수 없다(설명 문자열만 교체).

탈퇴 순서(삭제 원장 유실 방지): ① S3 `deletions/<student_id>.json`에 삭제 의도 기록(불변, 버전 관리) → ② DB 트랜잭션: 학생 잠금 → 세션 → 학생 삭제(CASCADE) → 같은 이메일의 `AUTH_OTP`·`OTP_RATE` 삭제 → 커밋 → ③ 204. ①이 실패하면 DB를 지우지 않고 503(앱은 재시도). ②가 실패하면 원장에 의도만 남는데, 복원 절차는 원장의 모든 `student_id`를 다시 삭제하므로 결과가 같다(같은 ID로 재요청해도 안전). 원장은 `student_id`와 시각만 담는다.

보존 기간:

| 데이터 | 보존 | 목적 |
|---|---|---|
| 운영 DB 사용자 데이터 | 탈퇴 즉시 삭제 | 서비스 |
| RDS 백업 | 7일 | 장애 복구. 복원 시 원장으로 재삭제 |
| S3 삭제 원장 | 1년, `student_id`·시각만 | 복원 후 재삭제 근거 |
| 애플리케이션 로그 | 14일, 이메일·코드·토큰·성적 없음 | 장애 분석 |
| 추천 결과 | 탈퇴 전까지(학기별 정리는 P1) | F-10 재조회 |

탈퇴 안내 화면·개인정보 처리방침에 이 표를 같은 내용으로 싣는다.

관측(CloudWatch 알람 → SNS → 백엔드 2명 메일, 외부 감시는 UptimeRobot 무료 5분):

| 대상 | 임계값(초기) |
|---|---|
| 외부 헬스 체크 | 연속 2번 실패 |
| EC2 상태 검사 | 2분 실패 → 알림 + EC2 자동 복구 |
| 재시작 한도 | systemd `OnFailure` → SNS |
| 메모리 / 스왑 / 디스크 | > 90% 5분 / > 256MB 10분 / > 80% |
| CPU 크레딧 | < 50 |
| 추천 503 비율 / AI FALLBACK 비율 | > 30% 15분 / > 50% 15분 |
| OTP 일 발송 | > 2,500 |
| RDS 남은 저장 / 연결 수 | < 4GB / > 15 |

로그: JSON 표준출력 → journald(500MB 상한) → CloudWatch Logs 14일. 요청 ID·run ID·`student_id`·릴리스 SHA 포함.

담당: 1차 백엔드 B(인프라·배포 담당), 2차 백엔드 A(1차가 2시간 안에 응답하지 않으면). 2026-12-27 변경. 1/7 제출~심사 기간, 수강신청 주간은 하루 1번 대시보드 확인.

인프라(`infra/`에 코드로): 공인 서브넷 `0.0.0.0/0 → IGW`, RDS 비공개 서브넷 2개(IGW 경로 없음). EC2 인바운드 80·443, 아웃바운드 443·5432(RDS SG만). VPC DNS·Amazon Time Sync. IMDSv2 필수·hop limit 1. Caddy 인증서 `/var/lib/caddy` caddy 소유 0700. IAM 작업별 권한은 ADR-002 §1.

### 6.7 테스트 전략

| 계층 | 확인 | 시점 |
|---|---|---|
| ① 도메인 단위 | 졸업요건, 온보딩 단계, 점수, 후보 생성, 행 정규화, 이메일 정규화, 학기·학년 계산 | 모든 PR |
| ② 계약 fixture | 4개 계약의 생산자·소비자 | 모든 PR |
| ③ 가상 학생 50명 | 졸업요건 경계 사례 10명은 팀이 직접 계산한 기대값, 나머지는 불변조건. 추천은 불변조건(시간 충돌·선수과목·학점 한도·이미 이수 0건, 전필·교필 우선 또는 POSTPONED_REQUIRED 경고, 점수 순서, 같은 입력 2회 동일) + 스냅샷 비교 | 모든 PR |
| ④ 통합 | API 흐름, Flyway V1 + validate, 오류 형식(인증 필터·multipart·프록시 오류 포함), 소유자 검증, 탈퇴 완결성(학생을 참조하는 FK 중 CASCADE 아닌 것이 있으면 실패하는 스키마 검사 + 전 테이블 삽입 후 삭제해 0행 확인 + 이메일 기준 테이블 삭제 + S3 원장), 추천 0개 시 `counted=false`·current 유지 | 모든 PR |
| ⑤ 경합 | 엔진 일시정지 훅으로: 같은 키 동시 2회, 다른 키 동시 2회(409), 계산 중 재업로드(INPUT_CHANGED), 계산 중 탈퇴, STALE 후 늦은 완료, FALLBACK 후 늦은 AI, 한도 직전 동시 2회, OTP 검증과 탈퇴 동시, 취소가 POST보다 먼저 도착, 학기 전환 시각을 걸친 실행, 응답 유실 후 설정 변경·같은 키 재전송(200) | 모든 PR |
| ⑥ 악용 | OTP 잠금·잠금 중 재발급, 발급 제한, 가입 여부 노출, ZIP 폭탄(합계 초과)·거대 공유 문자열·확장자 위장·다중 시트·10,000행, `X-Forwarded-For` 위조 | 모든 PR |
| ⑦ 부하·메모리 | 실제 t3.micro, 운영 구성 전부 켬. 지속 0.25 RPS 60분, 버스트 2.5 RPS 5분, 업로드+추천 동시, 배포 중 요청 | 12/31, 1/5 |
| ⑧ 운영 훈련 | 배포 실패·롤백, 재부팅, PITR 복원 + 원장 재삭제, SES 실제 수신·스팸함, 심사용 로그인·탈퇴·재로그인, 알림 수신, 종료 시간 측정 | 1/2~1/4 |
| ⑨ 실기기 E2E | 프론트 연동 | 1/5~1/6 |

부하 통과 기준:

- 성공률: 지속 시나리오에서 자동 재시도 포함 추천 성공(COMPLETED) ≥ 99%, 버스트 시나리오에서 30초 안에 성공 ≥ 90%(가정, 제품 목표로 확정 필요). 503 비율과 `stopReason` 분포를 함께 기록.
- 지연: 추천 서버 응답 p95 ≤ 6초(경과 시간), 그 외 API p95 ≤ 500ms. 엔진 CPU 시간 p95 ≤ 1초.
- 자원: `MemAvailable` ≥ 100MB 유지, 지속적 swap-in 없음, OOM·재시작 0회, 60분 지속 시나리오 종료 시 CPU 크레딧 > 50(시작 잔량 기록).

테스트 데이터: 가상 학생 50명은 저장소에 둔다. 실제 학생 샘플은 저장소에 두지 않고 환경변수 경로로만 읽으며 없으면 건너뛴다.

---

## 7. 일정

선행 의존성(업무 규칙·담당·데이터)을 기능 구현 앞에 둔다.

| 날짜 | 할 일 |
|---|---|
| 12/26 | 담당 지정, SES 신청, AWS Paid plan 전환, 첫날 버전 검증(ADR-001) |
| 12/27 | **§11 업무 결정표 확정**, API DTO 전체·상태 전이표·V1 DDL·4개 계약 record·fixture, ERD v5.2 공유, 도메인 구매, 기대값 작성자·실제 샘플 확보 |
| 12/28~29 | 업로드 → 졸업요건 → 추천 1회(제약 가지치기·규칙 기반 설명)가 이어지는 **최소 흐름**, 나머지 컨트롤러는 가짜 응답, 테스트 ①②④ 뼈대 |
| 12/30 | Swagger + §4.4 프론트 전달 |
| 12/30~1/4 | 기능 구현, 테스트 ③⑤⑥ |
| 12/31 | 엔진 CPU 측정(⑦ 1차), 노드 상한 결정 |
| 1/2~1/4 | 운영 훈련 ⑧ |
| 1/5~1/6 | 부하 ⑦ 2차, 실기기 ⑨, 최종 빌드 |
| 1/7 | 제출(심사 기간에도 서비스 유지, 심사는 데모 학기로 추천 확인) |

---

## 8. 마무리: 병목 재점검, 장애, 확장

### 8.1 병목 재점검

| 축 | 결정 | 남은 위험 | 재검토 기준 |
|---|---|---|---|
| ① 처리량 | 단일 서버, 부하 시험 통과가 출시 조건 | 미측정 | ⑦ 기준 미달 |
| ② 계산량 | 비트마스크·제약 가지치기·노드 상한, 동시 1개·대기열 0 | 엔진 CPU 미측정, 점수식 미확정 | p95 > 1초 |
| ③ 외부 지연 | 설명만 비동기·묶음 호출·동시 4건·검증·FALLBACK | 토큰·비용 미산정 | FALLBACK > 50% |
| ④ 발송 | 3단계 발급 제한 + 하루 3,000통 | SES 승인 지연 | 12/30까지 미승인 시 대체 발송 |
| ⑤ 정확성 | 업무 결정표·순수 함수·기대값·불변조건·결정성·스냅샷 | 업무 규칙 미확정(§11) | — |
| ⑥ 메모리 | 힙 384MiB, 업로드 사전 압축 해제 검사 | 미측정 | `MemAvailable` < 100MB |
| ⑦ 운영·비용 | 월 약 $40, 배포·복원·알림 절차 | — | 12/26 Paid plan 전환으로 크레딧 종료 위험 제거 |

### 8.2 장애 시나리오

| 장애 | 영향 | 대응 |
|---|---|---|
| 앱 프로세스 종료 | 수 초 | systemd 재시작, Caddy 재시도 |
| EC2 호스트 장애 | 중단 | 상태 검사 알람 → 자동 복구 |
| RDS 장애 | 중단 | PITR 새 인스턴스 → 엔드포인트 교체 → S3 원장 재삭제 확인 후 재개(RTO 목표 2시간) |
| OpenAI 장애 | 설명이 규칙 기반 | 자동 FALLBACK |
| SES 장애·한도 | 신규 로그인 불가(기존 세션 유지) | 알림, 수동 대응 |
| S3 장애 | 탈퇴 503(재시도), 배포 불가 | 알림, 복구 후 재시도 |
| 배포 실패 | 수십 초 | 자동 롤백, 실패 기록 |
| 적재 오류 | 추천 오류 가능 | 트랜잭션 롤백, 검증 후에만 추천 열기 |
| 2027-1 개설표 지연 | 일반 사용자 추천 불가 | `TERM_NOT_OPEN`, 이수 현황·졸업요건은 동작, 심사는 데모 학기 |
| 자가진단 양식 변경 | 업로드 실패 | 422로 문제 열 안내, 실패 수 알림, 파서 수정 |

### 8.3 확장 단계

| 단계 | 기준 | 할 일 |
|---|---|---|
| 0 | 현재 | t3.micro 1대, 엔진 동시 1개 |
| 1 | 503 비율이 높고, 엔진 CPU p95 ≤ 1초이며, 혼합 부하에서 다른 API p95·메모리 기준을 통과 | 엔진 동시 2개, 노드 상한 조정 |
| 2 | 메모리·CPU 크레딧 부족 | t3.small |
| 3 | 추천이 다른 API p95를 500ms 넘게 끌어올림 | 엔진 별도 인스턴스 + DB 작업 큐 |
| 4 | 서버 1대로 가용성·처리량 부족 | ALB + API 2대 |

서버가 2대가 되면 깨지는 가정: 기동 시 모든 RUNNING 정리(다른 서버 작업까지 죽임 → 인스턴스 ID 기록), IP 발급 제한 메모리 저장(→ DB/Redis), 프로세스 단위 동시 실행 상한(전체 2배), `@Scheduled` 중복 실행(→ ShedLock), 배포 flock(→ 순차 롤링).

---

## 9. 남은 확인 사항

| # | 항목 | 기한 |
|---|---|---|
| 1 | ~~추천 엔진(`recommend`)·`student` 패키지 담당 지정~~ → 2026-12-27 확정: recommend B, student A | 12/26 |
| 2 | SES 프로덕션 접근 신청 + 발신 도메인 검증 | 12/26 |
| 3 | AWS 계정 생성일 확인 후 Paid plan 전환 | 12/26 |
| 4 | 도메인 구매(HTTPS, 심사용 이메일) | 12/27 |
| 5 | §11 결정 P-1~P-8 팀 공유(특히 P-6 첫 추천 차감은 와이어프레임 문구 수정, P-7 `isStale` 배너는 프론트 동의), 전공별 수업 수 합계 최솟값(4학년 2학기만 0)을 노션 추천 규칙·와이어프레임 S11 6단계에 반영 | 12/30 |
| 6 | ERD v5.2 공유(DELETION_REQUEST 삭제, `course_id` null 허용, SECTION 비활성화 방식) | 12/27 |
| 7 | 졸업요건 기대값 10명 작성자, 실제 자가진단 샘플 | 12/27 |
| 8 | 학교 메일 플러스 주소 배달 여부 확인 | 12/27 |
| 9 | 팀원 DB 경험(PG 유지 확인) | 12/27 |
| 10 | 온보딩 PUT을 화면 단위로 묶을지(프론트) | 12/27 |
| 11 | OpenAI 설명을 P0로 할지 P1로 미룰지(백엔드 B, §10) | 12/27 |
| 12 | §4.4 프론트 전달 | 12/30 |
| 13 | 노션 "점수 계산 상세 설명"(꿀교양 평점·연강 감점·신입생 분반, §11 B6·§6.2 반영) 팀 확정 후 기능명세서 F-07 수정 | 12/30 |
| 14 | 학교 수업 사이 쉬는 시간 확인 → `score.consecutive.maxGapMinutes`(제안 10) 확정. 15분 격자에서 10은 간격 0분만 이어짐 | 12/30 |
| 15 | 다양성 `minDiff`·`poolSize`, 연강 감점 25/10, 꿀교양 환산식은 가상 학생 50명으로 조정(§6.7 ③) | 1/2 |

---

## 10. 1/7 우선순위 (P0 / P1)

원칙: 정확성·인증·삭제는 줄이지 않고, 설명 품질과 자동화 수준을 줄인다(Codex 전체 리뷰 제안 채택).

| 범위 | P0(1/7 필수) | P1(제출 후) |
|---|---|---|
| 업무 계약 | §11 업무 결정표의 학기·학년·과목 동일성·재수강·계절학기·학점·횟수 규칙과 예시 | 지원 교육과정·예외 유형 확대 |
| 추천 | 유효성 검증, 제약 가지치기 + 노드 상한, 정확한 `stopReason`, 상위 3개, 필수 경고, `isStale` | 점수 상한 가지치기, 고급 다양성 최적화 |
| 질문·설정 | precheck·must-courses check·최종 POST의 공통 검증, 설정 변경 후 재생성 안내 | 질문 초안 서버 저장 |
| 설명 | 규칙 기반 설명 | OpenAI 설명(§9 #11에서 P0 여부 결정) |
| 인증·심사 | OTP 제한, 세션, 동의, 반복 사용 가능한 심사 계정·데모 학기 | 세션 관리 화면 |
| 업로드·졸업 | 실제 파일 검증, 자원 상한, 교체 저장, 핵심 기대값 | 추가 양식 |
| 데이터·탈퇴 | V1 DDL, 멱등성·소유권·상태 제약, W01, 원장 선기록 탈퇴 | 추천 결과 학기별 정리 |
| 배포·운영 | HTTPS, 최소 권한, 재시작, 배포·롤백, 백업·복원 시험, 핵심 알림 | 자동 롤백의 세부 분기, 상세 대시보드 |
| 검증 | 핵심 경합·삭제·업로드 제한·도메인 기대값·실기기 E2E·혼합 부하 | fixture 확대, 회귀 자동화 |
| 개발 도구 | 빌드·마이그레이션·OpenAPI 검증 | 시간 상한을 넘는 NullAway·ArchUnit |

---

## 11. 업무 결정표

노션 "0. 추천 규칙 확정(12-24)"과 와이어프레임 v4를 대조해 채웠다(2026-12-27). 출처가 있는 것은 노션·와이어프레임이 원본이고, 출처가 없던 제안 P-1~P-8은 2026-12-27 백엔드 A가 제안대로 결정했다(**결정 P-n**으로 표시). 팀 공유는 §9.

### B1. 수강신청 전 질문 입력과 검증 (S11)

| 입력 | 규칙 | 출처 |
|---|---|---|
| 중요 순서 | FREE_DAY·HONEY·CONSECUTIVE의 순열, 항상 3개. 비중 4/2/1은 서버 설정값 | 추천 규칙 1장, S06 |
| 공강 요일 | 월~금 중 0개 이상. "최대한 반영, 보장 안 함" | S06 |
| 연강 기준 | NONE / AVOID_4_5H(기본) / AVOID_6H. NONE이면 연강 항목은 점수에서 제외 | S06 |
| 관심 분야(1학년) | 진로 ID 1개 이상, 매 학기 S11 1단계에서 재확인 | S05, S11 |
| 계절학기 | 과목 ID 0개 이상. "예"면 1개 이상 | S11 2단계 |
| 재수강 | 후보(C+ 이하, F 제외) 중 0개 이상 | S11 3단계 |
| 신청 가능 학점 | 정수 1~22, 기본 19. **학생 입력값을 그대로 신뢰**(19 초과는 안내만, 22 초과는 422). 서버는 직전 평점·이월 학점을 계산하지 않음 | S11 4단계, 기능명세서 0장 |
| 목표 학점 | 1 ~ 신청 가능 학점, 기본 min(신청 가능, 19). 초과 시 422 | S11 4단계 |
| 34학점 안내 | 1~3학년만. 2학기면 `minThisTerm = 34 − 1학기 취득 학점`, 목표가 더 작으면 경고만(진행 가능) | S11 4단계 |
| 꼭 듣고 싶은 과목 | 최대 8개(설정값), **순서가 우선순위**, 분반은 선택(고르면 고정) | S11 5단계 |
| 전공별 수업 수 | 2학년 이상·전공 확정만. 전공당 0~6, 합계 1~6(전필·전선·전탐 합친 개수). **4학년 2학기만 합계 0~6**(2026-12-27 결정, 남은 전공 과목이 없을 수 있음). 기본: 전공 하나 3, 주+부 2·1, 복수 2·2(제안값) | 추천 규칙 1·6장, S11 6단계 |
| 엔진의 학점 상한 | 목표 학점. 엔진은 목표 학점을 넘지 않고, `max(1, 목표 − 2)`학점 이상을 채운 조합만 유효로 본다. 빈 조합·0학점 과목만 있는 조합은 무효(목표 1~2학점일 때 빈 시간표가 추천 1개로 차감되는 것을 막음) | **결정 P-1** |

### B2. 꼭 듣고 싶은 과목 확인 (course.checkMust)

- 판정 문맥: 요청에 S11에서 이미 고른 재수강·계절학기·다른 꼭 듣고 싶은 과목을 함께 받는다. 재수강으로 고른 과목은 ALREADY_TAKEN으로 거절하지 않는다.
- 같은 과목을 재수강과 꼭 듣고 싶은 과목에 모두 넣으면 courseId 하나로 합치고 **꼭 듣고 싶은 과목의 순위**를 적용한다. 학기 학점은 한 번만 세고 졸업 학점에는 다시 더하지 않는다.
- 의미: **과목 1건의 수강 자격 확인**이며 추천 포함을 보장하지 않는다. 이름을 `eligible: true/false`로 둔다(`CONFIRMED`는 쓰지 않음).
- 불가 사유(와이어프레임 S11 5단계): ALREADY_TAKEN(이미 이수), SAME_NAME_TAKEN(같은 이름 과목 이수), NOT_OFFERED(이번 학기 미개설), PREREQ_UNMET(선수필수 미충족), YEAR_OR_MAJOR_RESTRICTED(학년·전공 제한), CONFLICTS_WITH_FIXED(신입생 고정 분반 또는 학생이 고정한 다른 분반과 충돌). 대안 문구: "다른 분반을 고르거나 다음 학기에 들어 주세요".
- 전필·교필과의 충돌: 이번 학기에 먼저 넣을 전필·교필(precheck와 같은 계산)과 **모든 분반이 겹치면** `conflictsWithRequired[]`에 겹친 과목 이름을 담아 경고. 과목은 목록에 남는다.
- 최종 실행에서 다시 검증한다. 자격이 없는 과목은 추천에 쓰지 않고, 전필·교필과 겹친 과목은 MUST_DROPPED_BY_REQUIRED, 일부만 넣었으면 MUST_PARTIAL 경고.
- 꼭 듣고 싶은 과목끼리 겹치면 입력 순서(위)가 먼저(추천 규칙 1장).

### B3. 재수강·계절학기

| 항목 | 규칙 | 출처 |
|---|---|---|
| 계절학기 | S11 2단계에서 고른 과목은 이번 실행에서만 **이수 완료**로 본다(등급 미상, 학점 인정). 업로드 파일에서 이미 **학점이 인정된(F 아닌)** 과목이면 무시하고, F만 있던 과목은 이번 실행에서 이수 완료로 본다. 같은 과목을 계절학기와 재수강에 모두 고르면 422(`INVALID_RECOMMEND_INPUT`, 이미 이수한 과목은 재수강할 수 없음). 저장하지 않음(다음 업로드가 원본) | S11 2단계, ERD SEASONAL_TAKEN은 1/7에 쓰지 않음(**결정 P-2**) |
| 재수강 후보 | 이수내역 중 C+ 이하, F 제외 | S11 3단계 |
| 재수강 선택 과목 | 이번 실행에서 "이미 이수" 제외 규칙을 풀어 후보로 다시 넣는다. 우선순위는 **꼭 듣고 싶은 과목 다음, 선택과목 앞**이며 탐색 순서가 아니라 유효 조건이다(§6.2 결정 2의 ① 우선 과목 확정 단계에서 판정). 학기 학점에는 포함하고, 졸업 학점에는 다시 더하지 않음(재수강은 기존 학점 대체) | **결정 P-3** |
| F | 미이수로 계산되어 자연스럽게 다시 추천. 교필·전필 F는 REQUIRED_F_RETAKE 경고(제한수업 안내) | S11 3단계 |
| 실행 내부 표현 | `EffectiveTranscript` = 업로드 원본 + 계절학기(완료) + 재수강 해제 목록. 과목마다 **기존 취득 인정**(졸업 학점 계산용)과 **이번 학기 재추천 허용**(엔진용)을 별도 속성으로 둔다. 졸업요건 계산과 엔진이 같은 값을 쓴다 | Codex 리뷰 |

### B4. 학기·학년

| 항목 | 규칙 | 출처 |
|---|---|---|
| 대상 학기 | 서울 시간 1/1부터 그 해 1학기, 7/1부터 그 해 2학기(12월까지는 그 해 2학기). 전환일은 설정값 | 추천 규칙 1장 |
| 학년 저장 | 온보딩에서 "대상 학기에는 몇 학년?"을 받아 `(grade, grade_term)` 저장 | 추천 규칙 1장, ERD 12-24 |
| 진급 | 학기 번호 = (학년 − 1) × 2 + 학기. `대상 학기 번호 = min(8, grade_term의 학기 번호 + n)`, n = `grade_term ≤ t < 대상 학기`인 정규 학기 t 중 LEAVE_TERM이 아닌 학기 수. 즉 기준 학기부터 대상 학기 **직전**까지 실제로 다닌 정규 학기 수만큼 올린다. 기대값: ① 2-1(2026-1) 기준, 휴학 없음 → 2026-2는 2-2 ② 2026-1 휴학 → 2026-2도 2-1 ③ 대상 학기 2026-2 자체가 휴학 → 2-2(구간 밖, 진급에 영향 없음) ④ 2026-1·2026-2 연속 휴학 → 2027-1도 2-1 | 추천 규칙 1장, 구간 정의는 Codex 리뷰 |
| 계절학기 | 진급 계산에 넣지 않음 | **결정 P-4** |
| 수정 | 설정 S15e에서 학년을 다시 입력하면 `(grade, grade_term=현재 대상 학기)`로 덮어씀. 자동 계산보다 우선 | S15e |
| 1학년 1학기 신입생 | 입학년도 = 대상 학기 연도이고 대상 학기가 1학기 | S00 |

### B5. 과목 동일성과 인정

| 항목 | 규칙 | 출처 |
|---|---|---|
| 매칭 | 과목코드 → COURSE_CODE → COURSE, 실패하면 정규화 이름 → COURSE | 개발 시작 안내(코드로 매칭) |
| 동일성 | 같은 COURSE면 같은 과목. COURSE는 정규화 이름이 같은 과목을 하나로 묶어 만든다(코드가 달라도 같음, 이름이 다르면 다름) | ERD v5.1 §6 |
| 미매칭 과목 | `course_id=null`로 저장, **파일의 이수구분 값 그대로** 총 학점·영역 학점에 인정, 특정 필수 과목 충족에는 쓰지 않음. S09에 "인식하지 못한 과목"으로 표시 | S09, **결정 P-5** |
| 반복 이수 | 채플은 이름이 다른 채플 2번(코드 반복은 중복 제거 안 함), `GraduationStatus`에 횟수로 표현 | 기능명세서 F-03·F-04 |
| 이름이 바뀐 과목 10쌍 | 다른 과목 | 기능명세서 0장 |

### B6. 점수식

| 항목 | 규칙 | 출처 |
|---|---|---|
| 합산 | 각 항목 0~100 × 비중(1순위 4, 2순위 2, 3순위 1)의 합 ÷ 계산한 항목의 비중 합 | 추천 규칙 1·3장, 기능명세서 F-07 |
| 공강 | 희망 요일이 있으면 그중 공강이 된 비율, 없으면 공강 일수 / 5 | 기능명세서 F-07 |
| 꿀교양 | 평점 단위는 **분반의 (과목, 교수)** 에타 평점(0~5, 엑셀 v6 "에타평점_최신"). 원본 0.00은 "평점 없음"으로 적재하지 않는다. 조합의 교선 중 평점이 있는 분반의 평점을 **학점 가중 평균** → `평균 ÷ 5 × 100`(설정 `score.honey.formula=LINEAR_0_5`, 구분이 약하면 `SHIFTED_1_5`: `(평균 − 1) ÷ 4 × 100`, 0 미만은 0). 평점 없는 분반은 평균에서 제외(불이익·이익 없음), 평점 있는 교선이 하나도 없으면 항목 제외. 예: 3학점 4.5 + 3학점 3.5 → 4.0 → 80점. 한계: 평가 인원수 없음, 학점이 후한지는 모름 | 추천 규칙 3장, 노션 "점수 계산 상세 설명"(12-27 제안) |
| 연강 | **덩어리**: 같은 요일에서 앞 수업 끝과 다음 수업 시작 간격이 `score.consecutive.maxGapMinutes` 이하이면 이어진 것으로 보고, 덩어리 길이 = 첫 수업 시작 ~ 마지막 수업 끝. 길이 ≥ 기준 시간(4.5h/6h)이면 연강(같아도 연강). 점수 = `max(0, 100 − Σ연강 (perBlock + perHour × 초과 시간))`, 초과 시간 = 길이 − 기준(시간 단위 실수). 기본값 perBlock 25, perHour 10, maxGapMinutes 10(제안). 예(4.5h): 5시간 덩어리 1개 → 30 감점 → 70점, 두 요일 → 40점. 연강 없으면 100, NONE이면 항목 제외. 시간 미정 분반은 덩어리 계산에서 뺀다. **주의**: 분반 시간은 15분 격자(§6.2)라 간격이 0·15·30분만 가능하므로 10분이면 간격 0분만 이어진다. 학교 쉬는 시간이 15분이면 15로 바꿔야 의도대로 동작(§9) | 기능명세서 F-07, 노션 "점수 계산 상세 설명"(12-27 제안) |
| 반올림 | 내부는 double, 응답 `score`는 정수 반올림. 정렬은 double로 | **결정 P-8** |
| 상한 가지치기 | P1(§10). 위 식에서 공강은 과목 추가 시 줄기만 하고 연강도 나빠지기만 하나, 증명·테스트 후 적용 | §6.2 |

### B7. 추천 횟수

- 범위: 학생·대상 학기별 **누적**(일별 초기화 없음, 대상 학기가 바뀌면 새로 셈), `[새로 추천 받기]`로 완료(추천 ≥1)된 실행만 셈. 단순 조회·실패·취소·0개는 차감 없음(추천 규칙 4장, S12·S13).
- 한도 N: 회의 18번 미정, "처음에는 넉넉하게". **결정 P-6: 설정값 기본 10**, OpenAI 비용 확인 후 조정. 심사용 계정은 무제한.
- 첫 추천도 차감하는가: 와이어프레임은 "[새로 추천 받기]를 누를 때만 횟수 차감"이라 적었으나 S11 [추천 받기]와 같은 API다. **결정 P-6: 첫 추천도 1회로 센다**(N에 포함). 와이어프레임 문구 수정 요청(§9).

### B8. 설정 변경 후 기존 추천

- 저장된 추천은 [새로 추천 받기] 전까지 바뀌지 않는다(S13 11번). 조회 응답 `isStale`로 "기준이 바뀌었어요" 표시(**결정 P-7**, 와이어프레임에 없으므로 프론트 공유 필요).
- 진로 변경(S15b): 확인창 [저장하고 새로 추천 받기](횟수 1회 사용) / [저장만]. 서버는 자동 재생성하지 않는다.
- 추천 기준(S15a): "새 기준은 다음 추천부터 적용돼요".

### 결정 요약 (2026-12-27, 제안대로 채택)

| # | 결정 | 위치 |
|---|---|---|
| P-1 | 엔진 유효 조합 = 목표 − 2학점 이상 ~ 목표 이하 | B1 |
| P-2 | 계절학기는 이번 실행에서만 이수 완료로 보고 저장하지 않음 | B3 |
| P-3 | 재수강 선택 과목의 우선순위 = 꼭 듣고 싶은 과목 다음 | B3 |
| P-4 | 계절학기는 진급 계산에 넣지 않음 | B4 |
| P-5 | 미매칭 과목은 파일 이수구분 그대로 학점 인정(필수 충족에는 미사용) | B5 |
| P-6 | 추천 횟수 N 기본 10(학생·대상 학기별 누적), 첫 추천도 1회로 셈 | B7 |
| P-7 | `isStale` 표시 추가 | B8 |
| P-8 | 점수는 내부 double, 응답 정수 반올림, 정렬은 double | B6 |
