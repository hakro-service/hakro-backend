# ADR-002. 배포 구조, 컴포넌트 구성, 추천 실행 방식

- 상태: 채택 (2026-12-26, Codex 2차 리뷰 반영)
- 날짜: 2026-12-26
- 결정자: 학로 백엔드 (2명)
- 관련: ADR-001 기술 스택 (규모 추정·병목 축 ①~⑦은 ADR-001 참고)
- 리뷰: Codex 1·2차 리뷰(2026-12-26) 반영. 12일 일정에 맞춰 줄인 항목과 3단계로 넘긴 항목은 §10

## 문제 정의

ADR-001의 단일 서버(EC2 t3.micro, 메모리 1GB, 기본 인프라 약 $37/월) 위에서 다음을 만족하는 배포·실행·모듈·추천 실행 구조가 필요하다.

- 메모리 1GB 안에서 OS·SSM Agent·리버스 프록시·JVM이 함께 동작 (⑥)
- 추천 계산(CPU)과 OpenAI 호출(외부 지연)이 다른 API를 막지 않음 (②③)
- 실패한 배포·작업·복원을 2명이 끝까지 처리할 수 있음 (⑦)
- 담당 미정 상태에서도 병렬 개발 (⑦)
- 12/30 Swagger 전달, 1/7 스토어 제출 (iOS는 HTTPS 필수, 심사 기간에도 서비스 유지)

## 1. 배포 구조

```
[Android/iOS 앱] ──HTTPS──▶ ┌──────── EC2 t3.micro (공인 서브넷, Elastic IP) ────────┐
[삭제 요청 웹 W01] ─HTTPS─▶ │ Caddy (:80 ACME·리다이렉트, :443 TLS)                    │
                            │   └▶ Spring Boot JAR (127.0.0.1:8080, systemd)          │
                            └──────┬──────────────┬───────────────┬────────────────────┘
                                   │ 5432 TLS     │ HTTPS         │ HTTPS
                       ┌───────────▼─────────┐ ┌──▼──────┐  ┌─────▼─────┐
                       │ RDS PostgreSQL      │ │ AWS SES │  │ OpenAI API│
                       │ PubliclyAccessible  │ └─────────┘  └───────────┘
                       │ =false, EC2 SG만 허용│
                       └─────────────────────┘
[GitHub Actions(main, OIDC)] ─ 빌드·테스트 ─▶ S3 releases/<SHA>.jar ─▶ 전용 SSM 문서로 배포
```

| 결정 | 선택 | 버린 대안과 이유 | 근거 |
|---|---|---|---|
| TLS 종료 | EC2 안의 Caddy(Let's Encrypt, HTTP-01) | ALB: 월 약 $20(가정), 대상 서버 1대 | 비용. iOS ATS → 도메인 필요(연 1~2만 원) |
| 실행 | JAR + systemd | Docker: 데몬·containerd 50~100MB(가정), 서버 1대·런타임 1개라 재현성 이점 작음 | ⑥. 재검토: 서버 2대 이상, 2GiB 전환, 런타임 추가 |
| 배포 | CI → S3 → 전용 SSM 문서 → 고정 배포 스크립트 | EC2에서 빌드(메모리 초과), CodeDeploy(설정 비용), Elastic Beanstalk(구성 요소 추가로 메모리 손해), ECS Fargate(프리티어 밖), SSH+scp(22번 포트·장기 키) | ⑥⑦ |
| 서버 접근 | SSM Session Manager, 22번 포트 닫음 | SSH 키 | 보안 |
| 비밀값 | Parameter Store SecureString(`/hakro/prod/*`) | Secrets Manager: 비밀값당 월 $0.4, 자동 교체 불필요 | 비용 |
| NAT | 사용 안 함 | — | 월 약 $40 회피 |
| 삭제 요청 웹(W01) | 같은 Spring 앱이 정적 HTML 제공 | 별도 호스팅 | 배포 대상 1개 유지 |
| SES 반송 | 계정 단위 suppression list + SNS → 팀 메일 | 반송 webhook 직접 구현 | 1/7 범위 |

### 네트워크

- EC2: Elastic IP + DNS A 레코드. 인바운드는 80·443만. IMDSv2 필수.
- Spring: `127.0.0.1:8080`에만 바인딩. Caddy 관리 API는 loopback. `/actuator/*`는 Caddy에서 외부 차단.
- RDS: `PubliclyAccessible=false`, 5432는 EC2 보안그룹만. JDBC는 `sslmode=verify-full` + RDS CA 번들.
- Caddy 인증서 저장 경로를 영구 디스크에 두고, 갱신 실패를 관측 대상에 넣는다.

### IAM (최소 권한)

| 주체 | 권한 |
|---|---|
| GitHub Actions 역할 | OIDC 신뢰 조건: `aud=sts.amazonaws.com`, `sub`=이 저장소의 `main` 브랜치(또는 보호된 `production` environment). PR 워크플로에는 운영 역할 없음. 권한: S3 `PutObject`(`releases/` 접두사만), 전용 SSM 문서 `SendCommand`(이 인스턴스만), `GetCommandInvocation` |
| EC2 인스턴스 역할 (앱·배포 스크립트·loader·에이전트가 공유) | `AmazonSSMManagedInstanceCore` 대신 **고객 관리형 정책**: SSM Agent 동작 권한, Parameter Store 읽기 `/hakro/prod/*`만 + 해당 KMS 키 복호화, S3 `GetObject` `releases/`만, S3 `PutObject` `deletions/`만(앱, 덮어쓰기 금지·버전 관리)·`reference/`만(loader), SES 발송(검증된 발신 주소만), CloudWatch Agent 지표·로그 쓰기(`hakro` 네임스페이스·로그 그룹만), SNS 발행(알림 토픽만). 삭제 원장 읽기·복원 작업은 운영자 IAM 사용자가 수행 |

- 관리형 정책 `AmazonSSMManagedInstanceCore`는 모든 파라미터 읽기(`Resource: "*"`)를 포함하므로 쓰지 않는다. 실제 인스턴스 역할로 다른 경로 읽기가 거부되는지 시험한다.
- 배포 버킷: 비공개, TLS 강제, 버전 관리 켬, 기존 `releases/<SHA>.jar` 덮어쓰기 금지(버킷 정책).
- Actions는 서드파티 액션을 커밋 SHA로 고정한다.
- 전용 SSM 문서는 임의 셸(`AWS-RunShellScript`)이 아니라 서버의 고정 배포 스크립트에 릴리스 SHA 하나만 전달한다.

## 2. 실행 방식

```ini
# /etc/systemd/system/hakro.service
[Unit]
StartLimitIntervalSec=300
StartLimitBurst=5
OnFailure=hakro-alert.service

[Service]
User=hakro
# root 소유, 0600 (systemd는 줄 끝 주석을 지원하지 않으므로 주석은 별도 줄에)
EnvironmentFile=/opt/hakro/env
ExecStart=/usr/bin/java \
  -Xms256m -Xmx384m \
  -XX:MaxMetaspaceSize=128m \
  -XX:+UseSerialGC \
  -XX:+ExitOnOutOfMemoryError \
  -jar /opt/hakro/current.jar
Restart=always
RestartSec=5
# 전체 종료 예산(HTTP·추천 실행기·AI 실행기)을 3단계에서 확정한 뒤 여유를 두고 설정
TimeoutStopSec=30s
```

대상 OS에서 `systemd-analyze verify`와 기동·종료·재부팅 시험으로 확인한다.

- 힙 값은 시작점이다. 기준은 측정(§7).
- SerialGC는 작은 힙의 출발점이며, GC 정지 동안 모든 API가 멈춘다는 점을 감수한다(응답 격리를 보장하지 않음).
- OOM 시 즉시 종료 → 재시작. 5분 안에 5번 실패하면 재시작을 멈추고 알림을 보낸다. 잘못된 설정·마이그레이션 실패는 재시작으로 해결되지 않으므로 수동 복구 절차(§5)를 따른다.
- 스왑 파일 1GB는 비상 완충이다. 지속적인 swap-in/out으로 응답 목표를 넘으면 부하 시험 실패로 본다.
- 재부팅 시험 1회: Caddy·앱·스왑이 부팅 후 자동으로 올라오는지 확인한다.
- `/opt/hakro/env`는 배포 스크립트가 Parameter Store에서 전체 값을 받아 검증한 뒤 임시 파일 → `mv`로 원자적 교체한다. 실패하면 기존 파일과 서비스를 유지한다. 스크립트는 `set +x`(trace 금지), SSM 출력에 비밀값을 남기지 않는다.

## 3. 배포 흐름

1. main 머지 → GitHub Actions: 빌드 + 테스트(Testcontainers). 워크플로 `concurrency: deploy-prod`, `cancel-in-progress: false`.
2. `s3://<배포버킷>/releases/<SHA>.jar`와 SHA-256 해시 업로드.
3. 전용 SSM 문서로 배포 스크립트 실행(인자: 릴리스 SHA). CI는 `GetCommandInvocation`으로 완료 상태와 종료 코드를 조회해 실패를 전파한다.
4. 서버 배포 스크립트 (`flock /opt/hakro/deploy.lock`):
   1. 임시 파일로 다운로드 → 해시 검증 → `/opt/hakro/releases/<SHA>.jar`
   2. 다운로드 전에 디스크 여유 확인. 릴리스는 최근 5개만 보관하되 **current·last-good·진행 중 릴리스는 정리 대상에서 제외**
   3. 비밀값 갱신(§2)
   4. `current.jar` 링크를 같은 파일시스템에서 원자적으로 교체 (`ln -s` 임시 링크 → `mv -T`)
   5. `systemctl restart hakro`
   6. 준비 확인(최대 90초, 요청당 타임아웃 3초): `/actuator/health/readiness`가 UP이고 응답의 `build.sha`가 기대 SHA와 같음. readiness에는 DB 연결·학기 개설표 스냅샷 준비가 포함되고 AI·SES는 포함하지 않는다.
   7. 외부 smoke test: `https://<도메인>/api/v1/health`(DNS·TLS·Caddy 경유)
   8. 성공 → `/opt/hakro/last-good` 에 SHA 기록. 실패 → `last-good`으로 되돌리고 같은 확인을 반복. 롤백으로 복구돼도 **배포 결과는 실패**로 종료한다.
   9. 종료 상태는 성공 / 실패-롤백 성공 / 실패-롤백 실패 / 첫 배포 실패(이전 버전 없음) 넷으로 구분해 CI에 남긴다.
5. 배포 기록: 릴리스 SHA, 시각, 결과, 설정 버전, 기준 데이터 버전을 `/opt/hakro/deploy.log`와 Actions 로그에 남긴다(비밀값 제외). 배포 시작 시 `deploy.inprogress` 표시를 남기고 끝에서 지운다. 재부팅 후 이 표시가 남아 있으면 준비 확인을 다시 하고 실패 시 last-good으로 복구한다.
6. 설정 규칙: 새 설정 키는 추가만 하고 기본값을 둔다. 직전 JAR가 새 설정 파일로도 기동할 수 있어야 하므로 롤백 시 설정은 되돌리지 않는다.

운영 규칙:

- 재시작 중 약 10~30초(가정, 미측정) 중단을 수용한다. 구·신 JVM 동시 기동은 하지 않는다.
- 수강신청 기간에는 배포하지 않는다. 배포와 F-13 적재는 같은 `flock`을 쓴다.
- 앱 종료: HTTP graceful 10초, 전체 순서·예산은 스펙 §6.6(합계 약 16초, `TimeoutStopSec=30s`). 종료 신호를 받으면 새 추천 실행을 받지 않고(503), 진행 중인 요청만 마친다.

### 마이그레이션 규칙

- 계약: **직전 JAR가 새 스키마와 새 버전이 쓴 데이터를 읽고 쓸 수 있어야 한다.**
- 금지(1/7 전까지): 컬럼·테이블 삭제와 이름 변경, 기본값 없는 NOT NULL 추가, 기존 값의 의미 변경, 직전 JAR가 모르는 enum 값을 쓰는 변경.
- 마이그레이션 파일 하나에 변경 하나. `lock_timeout`을 짧게(예 5초) 두어 잠금 대기가 90초 헬스 체크와 충돌하지 않게 한다.
- Flyway `repair`·검증 끄기를 자동 복구 수단으로 쓰지 않는다. 실패 시 수동 절차(§5).

## 4. 기준 데이터 적재 (F-13)

`loader`도 별도 JVM이므로 1GB에서 앱과 동시에 띄우지 않는다.

1. 배포와 같은 `flock` 획득
2. 앱 정지(사전 공지, 수강신청 기간 제외)
3. `java -Xmx384m -jar current.jar --spring.profiles.active=loader --spring.main.web-application-type=none --file=<v6.xlsx> --term=<학기>` (작은 DB 풀, 웹·스케줄러 빈 제외)
4. 한 트랜잭션 안에서 학기 단위로 교체하고 형식 검사·이전 학기 대비 변경 목록을 출력. 실패하면 전체 롤백(재실행 가능)
5. 검증 확인 후 `TERM.is_recommend_open` 변경
6. 앱 시작 → 기동 시 학기 개설표 스냅샷 생성 → §3의 준비 확인
7. 원본 엑셀은 버전을 붙여 비공개 S3에 보관(기준 데이터는 개인정보가 아님)

## 5. 백업·복구

- RDS: 자동 백업 보존 7일, 삭제 보호 켬, 삭제 시 최종 스냅샷.
- 목표(측정 전): RPO 15분 미만(PITR), RTO 2시간.
- 복원 시험 1회(1/3 전): PITR로 새 인스턴스 생성 → 보안그룹·파라미터 그룹 확인 → 엔드포인트 파라미터 교체 → 앱 재시작 → 데이터 확인 → 시험 인스턴스 삭제.
- 복원 후 재삭제: 복원 대상 DB 안의 기록은 복원 시점 이후의 탈퇴를 담지 못한다. 따라서 탈퇴할 때마다 DB 삭제보다 **먼저** **S3 삭제 원장**(비공개 버킷 `deletions/`, 객체 1개 = 불변 `student_id` + 삭제 시각, 버전 관리·덮어쓰기 금지, 보존 1년)에 기록한다. 복원 후에는 원장의 `student_id`를 모두 다시 삭제하고 확인한 뒤에야 서비스를 재개한다. `student_id`는 내부 UUID이므로 같은 이메일로 재가입한 새 계정과 구분된다.
- EC2 재생성: systemd unit, Caddyfile, 배포 스크립트, 스왑·CloudWatch Agent 설정을 저장소 `infra/`에 둔다.
- 수동 복구 절차서(`docs/runbook.md`): 배포 롤백 실패, 마이그레이션 실패, 재시작 한도 도달, 인증서 갱신 실패, DB 복원.

## 6. 관측

| 대상 | 방법 |
|---|---|
| 외부 가용성 | 외부 HTTPS 헬스 체크(Route 53 헬스 체크 또는 무료 외부 모니터) → 팀 메일 |
| EC2 | 상태 검사 실패 알람, CloudWatch Agent로 메모리·디스크·스왑, CPU 크레딧 잔량 |
| 앱 | 재시작·OOM(systemd `OnFailure`), 추천 실행 시간·503 비율·429 수, 파싱 실패 수, AI FALLBACK 비율 |
| RDS | 저장 공간, 연결 수, 여유 메모리 |
| 로그 | journald 크기 제한(예 500MB), 앱 로그 회전. 요청 ID·run ID·릴리스 SHA를 남기고 이메일·OTP·토큰·성적·엑셀 내용은 남기지 않음 |

- 알림 수신: 팀 메일(백엔드 2명). 출시 전에 테스트 알림을 실제로 받아 본다.
- 추가 비용: CloudWatch 사용자 지표·로그 월 $1~3(가정). 기본 인프라 $37과 별도로 계산한다.

## 7. 메모리 판정

"1GB에서 가능"은 주장하지 않는다. 운영 구성 전체(커널, SSM Agent, journald, CloudWatch Agent, Caddy, JVM)를 켠 혼합 부하 시험(로그인·업로드·추천·조회)에서 다음을 측정한다: JVM RSS, 호스트 `MemAvailable`, GC 정지, swap-in/out, 배포 순간 사용량. 학기 스냅샷·POI 객체·추천 후보는 모두 같은 힙 안에서 경쟁한다. 기준을 넘으면 ADR-001 순서(동시 작업 상한 축소 → 쿼리·객체 개선 → t3.small)로 대응한다.

## 8. 애플리케이션 구성: 기능별 패키지 모놀리스

단일 Gradle 프로젝트, 기능별 패키지. 모듈 사이는 Java 메서드 호출이며 JSON 직렬화 경계를 두지 않는다.

| 패키지 | 기능 | 담당 | 의존 대상 |
|---|---|---|---|
| `common` | 오류 응답 형식(ProblemDetail), 설정값, 학기 계산 등 범용 타입만 | A | — |
| `catalog` | 기준 데이터, F-13 적재, 학기 개설표 메모리 스냅샷 | A | common |
| `student` | F-02 온보딩, F-11 설정, 학생 생성·잠금·삭제 API, 입력 버전 | A (2026-12-27 확정) | catalog |
| `auth` | F-01 OTP, 세션 토큰, 인증 필터, 동의. 로그인 시 학생 생성·확인 | A | student |
| `transcript` | F-03 업로드·파싱 | A | catalog, student |
| `graduation` | F-04 졸업요건 계산(저장 안 함) | A | transcript, catalog |
| `recommend` | F-05 질문 접수, F-06·07 엔진, F-10 실행 수명주기, 설명 포트 | B (2026-12-27 확정) | graduation, catalog, student |
| `explain` | F-08 설명 포트 구현(OpenAI) | B | recommend(포트만) |
| `account` | F-12 탈퇴 API, W01 삭제 요청, **탈퇴 조정** | B | auth, student, recommend |

규칙:

1. 다른 패키지의 엔티티·리포지토리를 직접 쓰지 않고, 그 패키지의 공개 서비스와 record만 쓴다.
2. 순환을 막기 위해 의존을 뒤집는다: 인증 필터는 `auth`에(`common`은 `auth`를 모름), 설명 포트(`ExplanationGenerator`)는 `recommend`에(`explain`이 구현).
3. 타입 소유권: 공개 서비스의 입력·출력 record는 그 서비스를 제공하는 패키지가 소유한다. **예외: 역전한 포트의 입력·출력 타입은 포트를 소유한 패키지가 소유한다** (`ExplanationGenerator`의 요청·결과 record는 `recommend`). 학생 스냅샷·입력 버전·잠금 API는 `student`, 이수내역 계약은 `transcript`, 졸업요건 결과는 `graduation`, 후보·점수 결과는 `recommend`.
4. 노션의 4개 계약(업로드→졸업요건, 졸업요건→후보, 후보→점수, 점수→설명·저장)은 계약마다 Java record + 예시 fixture(JSON) + fixture 테스트를 저장소에 둔다. 소유 패키지가 변경을 승인하고, 변경 시 소비자 fixture 테스트도 통과해야 한다. null과 빈 목록, 정렬·동점 규칙, 과목·분반 식별자, 학기·규칙 버전 필드를 record에 명시한다.
5. ArchUnit 검사 범위: 패키지 순환 금지, 다른 패키지의 엔티티·리포지토리 접근 금지. 설정 시간 1~2시간 이내, 넘으면 코드 리뷰 규칙으로 대체.

### 인증 토큰

DB 세션 토큰. 랜덤 256비트 토큰을 발급하고 SHA-256 해시를 `AUTH_SESSION.token_hash`에 저장, 요청마다 조회(인덱스 조회, 2.5 RPS에서 부담 없음). 로그아웃·탈퇴 시 행 삭제로 즉시 무효화(스토어 요건). JWT는 검증 주체가 2개 이상이 되면 재검토.

### 잠금 순서 (전역 규칙)

학생 데이터를 바꾸는 모든 트랜잭션은 **학생 행(`STUDENT ... FOR UPDATE`) → 추천 실행 행** 순서로 잠근다. 대상: 추천 생성·완료·실패 정리, 이수내역 업로드, 설정 변경, 로그인 세션 발급, 탈퇴. 순서를 하나로 고정해 교착을 막고, 탈퇴와 다른 쓰기 사이의 경합을 학생 행 잠금 하나로 직렬화한다.

### 입력 버전

`STUDENT.input_version`(정수). 추천 결과에 영향을 주는 쓰기(이수내역 업로드, 프로필의 학년·학부 등, 시간표 기준·전공·진로·관심 분야·휴학 변경)는 학생 잠금 아래에서 **정규화 후 값이 실제로 바뀔 때만** 이 값을 1 올린다(표시 이름만 변경·같은 값 재저장은 올리지 않음, 필드 목록은 스펙 §4.4). 추천 실행은 시작 시 이 값을 `RECOMMEND_RUN.input_version`에 고정하고 완료 시 다시 비교한다.

### 탈퇴

- 조정: `account.AccountDeletionService` 하나. 앱 탈퇴(F-12)와 웹 삭제 요청(W01)이 모두 이것을 호출한다. `student`는 잠금·삭제 API만 제공한다.
- 순서: **S3 삭제 원장에 의도 먼저 기록**(실패 시 DB를 지우지 않고 503) → 한 트랜잭션: 학생 잠금 → 세션 정리 → `STUDENT` 삭제(하위 사용자 테이블은 `ON DELETE CASCADE`) → 같은 이메일의 `AUTH_OTP`·`OTP_RATE` 삭제. 커밋 후 원장 기록은 하지 않는다(유실 구간 제거, 스펙 §6.6).
- 온보딩 전 사용자: 로그인 시 `STUDENT` 행을 만들므로(F-01) 같은 경로로 삭제된다.
- 로그인: 세션 발급 트랜잭션도 학생 잠금 아래에서 계정 유효성을 재확인한다.
- 진행 중 작업: 추천 완료·설명 저장은 이메일이 아니라 **불변 `student_id`**로 학생 잠금을 다시 잡고, 학생이 없으면 저장하지 않는다. 같은 메일로 재가입한 새 계정에 이전 결과가 붙지 않는다.
- 이미 인증 필터를 통과한 쓰기 요청도 각 트랜잭션의 학생 잠금에서 학생 부재를 발견하면 401로 끝난다.
- 통합 테스트: 온보딩 전 탈퇴, 추천 계산 중 탈퇴, 반복 탈퇴, 탈퇴 후 같은 메일로 재가입.

## 9. 추천 실행: 엔진은 동기, AI 설명만 비동기

### 문제 정의

추천 요청 하나에 엔진 계산(목표 5초)과 AI 설명(2~5초, 가정, 실패 가능)이 들어 있다. 합치면 최악 약 10초로 모바일 기본 타임아웃(OkHttp 읽기 10초)과 겹친다. 결과·횟수 차감의 정합성은 지켜야 하고, AI 설명은 실패해도 규칙 기반 문장으로 대체할 수 있다.

### 비교

| 축 | A. 전부 동기 | B. 전부 비동기(202 + 조회) | **C. 엔진 동기 + 설명 비동기** |
|---|---|---|---|
| 응답 지연 | 최악 약 10초 | 조회 주기만큼 늦음 | 시간표 5초 안에, 설명은 나중 |
| 재시작 | 요청 실패 → 같은 키로 결과 확인 | 핵심 결과가 비동기라 유실·정리 대상 | 핵심 결과는 요청 안에서 끝남. 비동기 대상은 설명뿐이고 규칙 기반 문장이 이미 있음 |
| 구현 비용 | 가장 적음 | 작업 실행·복구·프론트 결과 조회 | 중간(설명 상태, 프론트는 설명 조회만) |

**결정: C.** 근거는 **핵심 결과를 먼저 반환하고 AI 지연을 분리한다**는 것이다. DB에 남는 RUNNING의 정리는 C에서도 필요하다(아래 규칙).

버린 대안: A — AI 지연(2~5초)이 매 요청의 응답 시간에 더해진다. B — 핵심 결과까지 비동기가 되어 프론트가 결과 조회 화면을 만들어야 하고 이점이 없다.
재검토: 큐는 대기를 만들 뿐 계산 용량을 늘리지 않는다(동시 1개·1~3초면 처리 용량 약 0.33~1건/초, 2.5 RPS 지속 시 60~87% 거절). 거절이 많으면 먼저 탐색량·실행 시간을 줄이고 → 동시 실행 수 → 인스턴스를 조정한다. 사용자가 긴 대기를 받아들여야 하는 상황이면 DB 작업 큐를 별도로 결정한다. 판단 지표: 버스트 지속 시간, 자동 재시도 후 성공률.

### 흐름

```
POST /api/v1/me/recommend-runs   (헤더 Idempotency-Key, 필수)
 ① 같은 (student_id, key) 실행이 있으면 → 아래 "멱등키 계약"대로 반환
 ② [트랜잭션 1, 짧게] 학생 잠금
      → 키 재확인(있으면 ①과 같이 응답)
      → 개설 여부(422) → 다른 RUNNING(409) → 이번 학기 차감 횟수 < N(429)
      → 엔진 실행기 자리 tryAcquire(동시 1개, 대기열 0). 실패 → RUN을 만들지 않고 503 + Retry-After: 2
        (학생 확인을 먼저 하므로 같은 학생의 중복 요청은 503이 아니라 409를 받는다)
      → 학생 입력·input_version·대상 학기·기준 데이터 버전을 불변 스냅샷으로 읽음
      → RECOMMEND_RUN(status=RUNNING, target_term, input_version, request_hash, started_at) 생성. 이후 완료·차감·current는 이 target_term 기준(학기 전환 중 완료돼도 시작 학기)
      커밋 실패 → 자리 반환
 ③ [트랜잭션 밖, DB 연결 없음] 엔진 계산 (스냅샷만 사용, 탐색 중 DB 접근 금지)
      → 노드 수 상한이 기본, 협력적 마감 5초는 안전장치(스펙 §6.2). stopReason = EXHAUSTED | NODE_LIMIT | TIME_LIMIT
      → 자리는 계산이 끝나는 finally에서만 반환
 ④ [트랜잭션 2, 짧게] 학생 잠금 → RUN 잠금
      → 학생 없음: 저장하지 않고 종료
      → RUN.status ≠ RUNNING(정리됨): 저장하지 않고 종료
      → STUDENT.input_version ≠ RUN.input_version: FAILED(INPUT_CHANGED)
      → 결과에 따라 아래 "결과 종류"로 전이
      → COMPLETED이고 추천 1개 이상이면: 추천 저장(규칙 기반 설명 포함) → counted=true → 이전 current 해제 SQL → 새 current 설정 SQL (이 순서를 명시적으로 실행)
      → 추천 0개 또는 FAILED면: counted=false, 기존 current 유지
 ⑤ 응답
 ⑥ [커밋 후] 추천이 1개 이상이면 AI 실행기에 제출(전역 동시 4건, 대기열 0)
      제출 실패 → 별도 짧은 트랜잭션에서 explanation_status=FALLBACK
      호출: 추천 1회당 1번(설명 3개 묶음), 타임아웃 8초, 재시도 0회, 모델·입출력 토큰 상한은 설정값
      검증: rank별 개수·길이·언급 과목이 추천안과 일치하지 않으면 FALLBACK(스펙 §6.6)
      저장: 학생 잠금 → RUN 잠금 → explanation_status가 PENDING일 때만 DONE으로(늦은 응답이 FALLBACK을 뒤집지 않음)

GET /api/v1/me/recommend-runs/{runId}  (소유자 검증: runId가 내 student_id의 것이 아니면 404)
  응답: runStatus(RUNNING도 200으로 반환), failReason, stopReason, recommendations[0..3], explanationStatus, isStale (스펙 §4.3)
```

### 결과 종류와 횟수 차감

횟수 범위는 `(student_id, target_term)`. `counted=true`인 실행 수로 계산한다.

| 결과 | 상태 | 응답 | 차감 |
|---|---|---|---|
| 유효한 조합 1~3개를 찾음(마감 전 완료) | COMPLETED | 200 | 1회 |
| 유효한 조합을 찾았으나 노드·시간 상한으로 탐색 중단 | COMPLETED, `stopReason=NODE_LIMIT/TIME_LIMIT` | 200 | 1회 |
| 끝까지 탐색했고 조합 없음 확정 | COMPLETED, 추천 0개 + 막는 조건 목록(F-07), `stopReason=EXHAUSTED`, 기존 current 유지 | 200 | **차감 안 함** (2026-12-26 결정) |
| 상한까지 유효한 조합을 못 찾음 | FAILED(`SEARCH_LIMIT`) | 200 + `runStatus=FAILED`. "불가능"으로 설명하지 않음 | 차감 안 함 |
| 계산 중 입력이 바뀜 | FAILED(`INPUT_CHANGED`) | 200 + `runStatus=FAILED` | 차감 안 함 |

- 추천은 0~3개일 수 있다. 응답의 `recommendations`는 길이 0~3 배열이다.
- 추천 0개면 AI를 호출하지 않고 `explanationStatus=NOT_APPLICABLE`.
- current로 지정하는 것은 추천이 1개 이상인 COMPLETED만이다(제약: `is_current → status=COMPLETED`).

### 멱등키 계약

`(student_id, idempotency_key)` 유니크, 키 NOT NULL. `request_hash`는 요청 본문의 정규화 해시.

| 기존 실행 | 같은 키 재요청 |
|---|---|
| 없음, 서버 BUSY | RUN 없이 503. 앱은 **같은 키로** 지터를 두고 최대 3번 자동 재시도 |
| RUNNING | 202 + `runId` + 조회 URL |
| COMPLETED | 기존 결과 200. 추가 차감·AI 재호출 없음 |
| FAILED | 기존 실패 200. 새 계산은 사용자가 명시적으로 다시 누를 때 **새 키**로 |
| FAILED(CANCELLED), `request_hash` null(취소가 POST보다 먼저 와서 만든 선기록) | **해시 비교보다 먼저** 확인해 본문과 무관하게 200 + FAILED(CANCELLED). ①과 ②의 잠금 후 키 재확인 모두 적용(스펙 §4.3) |
| 같은 키, 다른 요청 본문 | 409 `IDEMPOTENCY_KEY_REUSED` |

앱은 응답 유실·502·연결 종료 시 같은 키로 다시 보내 결과를 확인한다.

### 정리 규칙

| 상황 | 처리 |
|---|---|
| 동시에 두 실행 | 학생 잠금이 1차, 부분 유니크 인덱스 `(student_id) WHERE status='RUNNING'`이 2차 → 409 |
| 기동 시 남은 RUNNING | readiness를 켜기 전에 FAILED(`PROCESS_RESTARTED`)로 정리 |
| 실행 중 오래된 RUNNING | 스케줄러가 주기적으로 `started_at` 기준 60초 초과 RUNNING을 FAILED(`STALE`)로 전환. 정상 예외는 즉시 FAILED 처리하고 이것은 누락 보정용. 정리돼도 실제 계산이 살아 있으면 실행기 자리는 finally까지 유지 |
| 기동 시 남은 PENDING 설명 | FALLBACK |
| 실행 중 오래된 PENDING 설명 | 같은 스케줄러가 설명 마감(예 30초) 초과 PENDING을 FALLBACK으로 |
| 상태 전이 | 모두 학생 → RUN 잠금 아래 `WHERE status=...` 조건부 갱신, 갱신 건수 1 확인. 0이면 결과 저장까지 롤백 |
| 배포 종료 | 새 실행 거절(503) → 진행 중 계산 완료 대기 → 새 AI 제출 생략(FALLBACK). 종료 순서·시간 예산은 3단계에서 확정 |

### 앱 조회 계약 (프론트 전달)

- 추천 요청 타임아웃 15초 이상.
- 200 응답의 `explanationStatus=PENDING`이면 2초 간격, 최대 15초 조회. DONE/FALLBACK/NOT_APPLICABLE이나 `runStatus=FAILED`면 중단. 15초가 지나면 받은 규칙 기반 설명을 그대로 표시.
- 화면 재진입 시 다시 조회. 늦게 온 이전 `runId`의 응답으로 화면을 덮어쓰지 않도록 `runId` 비교.
- 2초 조회 부하는 혼합 부하 시험에 포함한다.

### 숫자 (가정은 표시)

| 항목 | 값 |
|---|---|
| 엔진 마감 | 5초(기능명세서) |
| 서버 응답 예산 | 6초 이하(학생 잠금·DB 풀 획득·저장 시간 포함) |
| 앱 타임아웃 권장 | 15초 이상 |
| AI 호출 | 추천 1회당 1건 → 학기당 약 6,000건 |
| 엔진 동시 실행 | 1개, 대기열 0. 실행 1~3초(가정)면 처리 용량 약 0.33~1건/초. 부하 시험 후 조정 |

### 다른 실행 상한

| 대상 | 상한 | 비고 |
|---|---|---|
| 엑셀 업로드 | 동시 1개, 대기열 0(바쁘면 503) | 수치와 파싱 경로는 스펙 §5.4가 원본(파일 1 MiB, 요청 1.1 MiB, 시트 1개, 행 1,000, 열 30, 압축 해제 합계 5 MiB) |
| OpenAI | 전역 동시 4건, 대기열 0 | 자리가 없으면 즉시 FALLBACK. 추천 실행기 자리와 DB 연결을 반환한 뒤 사용 |
| Hikari 풀 | 10(가정) | 외부 호출 중에는 연결을 잡지 않음 |

### ERD·API 변경

- `STUDENT`: `input_version` 추가.
- `RECOMMEND_RUN` 외 ERD 변경 전체: 스펙 §6.5(ERD v5.2)가 원본. 요약: `idempotency_key`, `request_hash`, `input_version`, `data_version`, `engine_version`, `started_at`, `completed_at`, `fail_reason`, `stop_reason`, `counted`, `explanation_status`, `request_snapshot`과 유니크·부분 유니크·체크 제약.
- `RECOMMENDATION`: 설명 상태는 RUN 단위이므로 추가하지 않음. `ai_explanation`에는 규칙 기반 문장을 먼저 저장하고 DONE 시 교체.
- `AUTH_SESSION`: `refresh_token_hash` → `token_hash`.
- `POST /me/recommend-runs`: 200(완료·실패 결과), 202(같은 키 RUNNING), 409, 429, 503. `GET /me/recommend-runs/{runId}` 응답 필드 위와 같음.

## 10. 12일 일정에 맞춰 줄인 것

| 제안 | 이번 결정 | 이유 |
|---|---|---|
| CI에서 직전 JAR로 새 스키마 호환 자동 검증 | 자동화는 하지 않음. §3 금지 목록 + **마이그레이션이 있는 배포마다 수동 시험 1회**(새 마이그레이션 → 새 버전으로 쓰기 → 직전 JAR로 읽기·쓰기). UNIQUE·CHECK 추가도 구버전 쓰기를 깨뜨릴 수 있으므로 시험 대상 | 자동화에 하루 이상 |
| systemd `LoadCredential` | `EnvironmentFile` + root 0600 + 로그 차단 | 전환 비용을 미루고 파일 권한·로그 차단으로 시작 |
| 비동기 작업 자동 재개 | 하지 않음. 미완료는 FAILED/FALLBACK으로 정리 | 1차 리뷰가 허용한 대안 |
| AI 자리 대기(2초) | 하지 않음. 대기열 0, 즉시 FALLBACK | 규칙 기반 설명이 이미 있음 |

3단계(상세 설계)로 넘긴 항목: RUNNING·PENDING 정리 스케줄러 주기, 종료 순서·시간 예산, 업로드 ZIP 제한 수치·파싱 경로, EC2 아웃바운드·DNS·IGW 경로와 인증서 저장소 권한(`infra/`), 관측 1차 대응자·임계값·원격 로그 보존 기간, 복원 시험·추가 스냅샷·DNS 비용.

## 11. 남은 확인 사항

1. ~~추천 엔진(`recommend`)과 `student` 패키지 담당~~ → 2026-12-27 확정: `recommend` B, `student` A. 인프라(`infra/`, `.github/`)는 B. 상세는 로드맵 "역할 분담"
2. ~~앱 심사용 로그인 방식~~ → 스펙 §6.1에서 결정(심사용 이메일 허용 목록 + 고정 코드 + 데모 학기, 업데이트 심사를 위해 계속 켜 둠). 이 항목의 "심사 후 끄기" 제안은 대체됨
3. 도메인 구매·DNS
4. 프론트 전달: §9 "앱 조회 계약"과 멱등키 계약
