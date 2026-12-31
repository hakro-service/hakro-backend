# 학로 Git 협업 규칙

> 목적: 학로 백엔드 2명(A·B)의 Issue, Branch, Commit, Pull Request, Review, Merge, CI 규칙을 하나로 맞춘다.

- 날짜: 2026-12-27
- 출처: FinGuard `docs/08-git-collaboration-convention.md`를 학로에 맞게 옮겼다. 바꾼 점과 근거는 [ADR-003](../adr/003-collaboration-and-quality-gate.md).
- 이 문서가 규칙의 **기준**이다. `CONTRIBUTING.md`, `.github/` 템플릿, `build.gradle.kts`와 어긋나면 이 문서를 먼저 고치고 나머지를 맞춘다.

---

## 1. 기본 흐름

`develop` 통합 브랜치를 두는 Git Flow 변형을 쓴다.

```text
Issue 생성
↓
develop에서 Branch 생성
↓
개발 + 테스트 (TDD, 계획의 Step 단위)
↓
Commit / Push
↓
Pull Request (base = develop)
↓
CI: ./gradlew check + SonarCloud Quality Gate
↓
상대 팀원 Review → 승인
↓
develop Merge (Merge commit) → Issue 자동 Close
```

배포는 `main`에서만 일어난다(ADR-002 §3). `develop`을 배포하려면 Release PR을 연다.

```text
develop → Release PR (base = main) → CI + Review → main Merge → 배포 워크플로
```

핵심 원칙:

> **모든 작업은 Issue에서 시작한다.**
>
> **`main`과 `develop`에는 직접 Push하지 않는다.**
>
> **모든 변경은 PR과 상대 팀원의 Review를 거친다.**
>
> **`main`은 배포 가능한 상태만 담는다.**

---

## 2. Issue

### 2.1 단위

- 구현 계획(`docs/superpowers/plans/`) 하나를 Issue 하나로 만든다.
- 다음 경우에는 계획 안의 Task 묶음을 별도 Issue로 나눈다.
  - 담당자가 다른 Task. 예: 계획 01 Task 5(계약 record)는 B가 맡는다.
  - 다른 사람이 먼저 기다리는 Task. 예: 계획 01 Task 1(골격)은 12/28 오전에 먼저 Merge한다.
- Issue 하나 = Branch 하나 = PR 하나.

### 2.2 본문

템플릿(`.github/ISSUE_TEMPLATE/`)이 필수 항목을 받는다: 목적, 기능 ID·계획 번호, 작업 내용, 완료 조건, 담당 패키지, 담당자.

```text
[FEAT] 추천 점수 계산 (계획 02)
```

### 2.3 사이드바 네 항목

Issue와 PR **양쪽에** 지정한다. Issue 템플릿은 Label만 자동으로 붙인다.

| 항목 | 의미 | 값 |
|---|---|---|
| Labels | 작업 종류 | §5.2 |
| Milestone | 작업 마감 | §2.4 |
| Projects | 작업 상태 | `Todo → In Progress → Done` |
| Assignees | 담당자 | A 또는 B |

### 2.4 Milestone

로드맵 일정의 마감 세 개를 Milestone으로 둔다. Milestone이 비어 있으면 진척 집계에서 빠진다.

| Milestone | 마감 | 포함 |
|---|---|---|
| `M1 계약·Swagger` | 12/30 | 01, 02, 04, 12 |
| `M2 기능 완료` | 1/3 | 03, 05~11, 13 |
| `M3 출시` | 1/6 | 14, 출시 전 수정 |

---

## 3. Branch

### 3.1 브랜치 종류

```text
main            배포 가능한 상태. Release PR과 hotfix만 받는다
└─ develop      통합. 저장소 기본 브랜치
   └─ {type}/{issue}-{설명}   Issue 단위, Merge 후 삭제
```

저장소 기본 브랜치는 `develop`이다(2026-12-29 변경). Issue 사이드바의 Create a branch와 새 PR의 base가 자동으로 `develop`이 된다. Release PR과 hotfix PR은 base를 `main`으로 직접 고른다.

### 3.2 이름

형식은 `{type}/{issue-number}-{short-description}`이고 영문 소문자와 `-`만 쓴다. type은 §5와 같다.

```text
feat/3-foundation-skeleton
feat/7-recommend-scoring
chore/9-quality-gate
docs/12-swagger-handoff
```

```bash
git checkout develop
git pull origin develop
git checkout -b feat/7-recommend-scoring
```

### 3.3 출시 후 긴급 수정(hotfix)

원칙은 `develop`을 거치는 것이다. 다만 `develop`에 아직 배포하면 안 되는 변경이 섞여 있으면 다음 순서로 처리한다.

1. `main`에서 `hotfix/{issue}-{설명}`을 만든다.
2. PR(base = `main`)을 열고 Review를 받은 뒤 Merge하고 배포한다.
3. 바로 `main → develop` PR을 열어 되돌려 넣는다.

수강신청 기간에는 배포하지 않는다(ADR-002 §3).

---

## 4. Commit

### 4.1 형식

```text
type: subject

- 무엇을, 왜 바꿨는지
```

- scope 괄호는 쓰지 않는다. `feat(score): …`가 아니라 `feat: …`로 쓴다. 대상 패키지는 subject에 쓴다.
- subject는 50자 이내 개조식으로 쓰고, 끝에 `.` `!` `?`를 붙이지 않는다.
- body는 bullet로 쓰고 한 줄 72자 이내를 권장한다. **어떻게 구현했는지보다 무엇을, 왜 바꿨는지**를 쓴다.

```text
feat: 추천 점수에 연강 감점 추가

- 덩어리 단위로 감점해 3연강과 4연강의 차이를 드러냄
- 간격·감점값은 설정값, 기본값은 노션 제안값(스펙 §11 B6)
```

### 4.2 한 Commit에 하나의 목적

가능하면 커밋을 나눈다. 계획의 Step은 이미 "테스트 → 구현 → 커밋" 단위로 쓰여 있으니 그대로 따른다. 여러 type이 섞이면 `fix > feat > refactor > docs > style > test > chore` 순서로 하나를 고른다.

---

## 5. Type과 Label

### 5.1 Commit Type

| Type | 의미 |
|---|---|
| `fix` | 버그 수정 |
| `feat` | 새 기능 |
| `refactor` | 동작 변경이 없는 구조 개선 |
| `docs` | 문서만 변경 |
| `style` | 의미가 변하지 않는 포맷팅 |
| `test` | 테스트만 추가·수정 |
| `chore` | 빌드, 의존성, CI, 설정 등 production 코드 변경이 없는 작업 |

### 5.2 Label

Label은 Commit Type과 같은 어휘를 쓴다. PR 제목 접두사도 이를 대문자로 쓴다(`[FEAT]`, `[FIX]`, `[REFACTOR]`, `[DOCS]`, `[STYLE]`, `[TEST]`, `[CHORE]`).

다음 두 Label은 type과 축이 다르며, type Label과 함께 붙인다.

| Label | 의미 |
|---|---|
| `contract` | 계약 record 4개, API 응답 형식, enum 변경(§10 절차 대상) |
| `security` | 인증·OTP·세션·탈퇴·개인정보 로그에 영향 |

Issue 템플릿과 자동으로 붙는 Label: Bug → `fix`, Feature → `feat`, Task → `chore`(refactor·test·style·docs는 등록 후 바꾼다).

---

## 6. Pull Request

### 6.1 여는 조건

- Issue가 있고, 그 Issue의 브랜치에서 작업했다.
- 로컬에서 `./gradlew check`가 통과한다(Docker 실행 중).
- 계약이나 API를 바꿨다면 §10 절차를 거쳤다.

### 6.2 제목과 본문

- 제목: `[TYPE] 작업 요약`. 예: `[FEAT] 추천 점수 계산 (계획 02)`. Release PR은 `[RELEASE] develop → main (날짜)`, 되돌려 넣는 PR은 `[CHORE] main → develop 반영`.
- Release PR 본문에는 포함된 PR 목록, 마이그레이션 여부(ADR-002 §10 수동 시험 대상), 배포 시각만 적는다. 기능 체크리스트는 각 기능 PR에서 이미 확인했다.
- 본문은 템플릿(`.github/pull_request_template.md`)을 채운다. `closes #번호`, 기능 ID·계획 번호, 테스트 결과를 적는다.

### 6.3 Issue 연결 주의

GitHub의 자동 연결·Close는 기본 브랜치(`develop`)에 Merge될 때만 동작한다.

- 기능 PR(base = `develop`)은 본문의 `closes #12`로 Issue가 연결되고, Merge되면 자동으로 닫힌다.
- base가 `main`인 PR(hotfix)은 `closes`가 동작하지 않는다. 사이드바 **Development**에서 Issue를 직접 연결하고, Merge 후 작성자가 **직접 Close**한다.

---

## 7. Review

- 작성자를 뺀 1명 이상이 승인한다. 2명 팀이므로 사실상 **상대 팀원이 승인**한다. 셀프 승인은 하지 않는다.
- 상대가 Review할 수 없는 상황이어도 Review 없이 Merge하지 않는다. hotfix도 승인이 필요하므로 그 대안이 아니다. 상대가 없을 때 운영 문제가 생기면 **코드 배포는 멈추고** ADR-002의 기존 복구 절차(last-good 롤백, 설정 변경)만 쓴다.
- 리뷰 요청 후 **반나절(4시간) 안에** 첫 응답을 목표로 한다(가정: 일정이 10일뿐이라 하루를 넘기면 후속 계획이 밀린다).

확인 항목:

- 스펙·계획·계약 준수
- 학로 불변식(§11) 위반 여부
- 테스트가 있는지, 실패 경로를 다루는지
- 예외 처리와 오류 응답 형식(ProblemDetail + `code`)
- 보안: 로그에 OTP 코드·토큰·이메일이 남지 않는지
- 이름, 중복, 관련 없는 변경이 섞였는지

---

## 8. Merge

### 8.1 보호 브랜치

`main`과 `develop`에 같은 설정을 건다.

```text
Require a pull request before merging
Require approvals: 1
Dismiss stale approvals when new commits are pushed
Require status checks to pass: build, repository-contract
Require branches to be up to date before merging
Require conversation resolution before merging
Require linear history: 끔 (Merge commit을 쓰므로)
Block force pushes, 삭제 금지
```

"up to date" 조건은 두 PR이 같은 옛 `develop`에서 각각 통과한 뒤 차례로 Merge될 때 생기는 결합 오류를 막는다. 앞 PR이 Merge되면 뒤 PR은 `develop`을 받아 CI를 다시 돌린 뒤 Merge한다.

### 8.1.1 처음 설정하는 순서

필수 검사는 한 번 이상 실행된 뒤에야 목록에 나타나므로 다음 순서로 건다.

1. 협업 규칙 문서·템플릿·`structure.yml`을 `main`에 첫 커밋으로 올린다(보호 전이라 직접 Push 가능한 유일한 시점).
2. `main`에서 `develop`을 만든다. 저장소 기본 브랜치는 처음에 `main`으로 두었다가 2026-12-29 `develop`으로 바꿨다(§3.1).
3. 두 브랜치에 PR·승인·대화 해결·force push 차단을 건다. 필수 검사는 아직 `repository-contract`만 건다(1에서 이미 실행됨).
4. 계획 01 Task 1(골격) PR은 리뷰와 `repository-contract`만으로 Merge한다. 이 PR은 아직 CI가 없으므로 PR 본문에 로컬 `./gradlew test` 결과를 붙인다.
5. 계획 01 Task 7(CI) PR에서 `build`가 처음 실행되면, Merge 전에 필수 검사에 `build`를 추가한다. 그 뒤로는 모든 PR이 `build`를 통과해야 한다.

### 8.2 방식

**Merge commit만** 허용한다. Squash와 Rebase는 끈다.

- 기능 브랜치의 커밋을 그대로 남긴다. 계획의 Step 커밋이 그대로 이력이 된다.
- 회귀를 찾을 때 `git bisect`가 PR 전체가 아니라 커밋 하나 단위로 좁혀진다.

### 8.3 커밋 정리가 전제다

Merge commit은 중간 커밋을 모두 남기므로, 남길 가치가 없는 커밋은 Push 전에 정리한다.

남기지 않는 것: CI 재실행용 빈 커밋, 직전 커밋의 오타 수정, `wip`·`수정` 같은 빈 메시지.

```text
git rebase -i develop     # 자기 교정 커밋을 앞 커밋에 합친다
git commit --amend        # Push 전 직전 커밋 수정
```

기능 브랜치에서는 force push를 할 수 있지만, **리뷰가 시작된 뒤에는 하지 않는다**(리뷰어가 보던 기준점이 사라진다).

---

## 9. 품질 게이트

`./gradlew check` 하나로 로컬과 CI가 같은 기준을 쓴다. 설정은 계획 01 Task 7이 만든다.

```text
./gradlew check
→ test                            단위 + 통합(Testcontainers) + ArchUnit + 계약 fixture
→ checkstyleMain / checkstyleTest NAVER 규칙, warning(빌드를 멈추지 않음)
→ jacocoTestCoverageVerification  LINE 80%
→ enforceTestPresence             테스트 소스가 없으면 실패
```

CI는 이어서 `./gradlew bootJar`로 배포 JAR가 만들어지는지 확인하고, `./gradlew sonar`로 SonarCloud Quality Gate 결과를 기다린다(`sonar.qualitygate.wait=true`, 대기 600초). Gate가 실패하면 CI도 실패한다.

### 9.1 Coverage

- 기준: **LINE 80%**. 미달이면 `check`가 실패하고 PR을 Merge할 수 없다.
- 제외 대상(합의, 2026-12-27):

| 패턴 | 사유 |
|---|---|
| `**/*Application.class` | Spring Boot 실행 진입점. 검증할 분기가 없다 |
| `**/*Config.class`, `**/*Config$*.class` | `@Configuration` 빈 조립만 담는다. 로직은 빈 클래스로 빼고 그 클래스를 테스트한다. 중첩 클래스도 함께 뺀다(SonarCloud는 파일 단위로 빼므로 범위를 맞춘다) |
| `**/web/stub/**` | 계획 12의 가짜 응답 컨트롤러. 실제 구현으로 바뀌면 지운다 |

- 제외 대상을 늘리려면 상대 팀원의 동의를 받고, 이 표와 `build.gradle.kts`의 `coverageExclusions`를 같은 PR에서 고친다.
- `*Config`에 분기나 계산을 넣지 않는다. 넣으면 제외 대상이라 검증되지 않는다.

### 9.2 enforceTestPresence

테스트 소스가 하나도 없으면 `test`가 `NO-SOURCE`가 되고 Coverage 검사가 `SKIPPED`로 통과한다. 즉 테스트를 전혀 쓰지 않으면 게이트를 그냥 통과한다. 이 경로를 막으려고, 제외 대상이 아닌 production 코드가 있는데 테스트가 없으면 빌드를 실패시킨다.

### 9.3 SonarCloud

- 서비스: SonarCloud(sonarcloud.io)의 **OSS 플랜**(무료). 저장소가 공개이고 MIT 라이선스(`LICENSE`)라서 쓸 수 있다. 일반 Free 플랜은 `main`과 `main` 대상 PR만 분석해 `develop` 대상 PR을 볼 수 없으므로 쓰지 않는다. 서버를 직접 운영하지 않는다.
- Quality Gate: Sonar way를 복사한 **`hakro`** Gate를 프로젝트 기본으로 지정한다. 신규 코드 조건은 다음과 같다.
  - Reliability(버그) A
  - Security(취약점) A
  - Maintainability A
  - 새 Security Hotspot 모두 검토
  - 신규 코드 Coverage 80% 이상
  - 신규 코드 중복 3% 이하
  - **추가: 신규 코드의 Major 이상 Issue 0건**(FinGuard 권장안). Blocker Issues·Critical Issues·Major Issues 3개 조건을 각각 `> 0`이면 실패로 건다(2026-12-27 설정 완료).
- 내부 PR과 push에서 `SONAR_TOKEN`이 없으면 CI가 **실패**한다. 토큰이 빠져 Sonar 없이 통과하는 경로를 막기 위해서다.
- 장애 예외: SonarCloud 장애가 30분을 넘으면, 두 사람이 합의해 그 PR만 Sonar 없이 Merge할 수 있다. 이때 PR에 `sonar-skip` Label과 장애 시각·SHA를 남기고, 복구 후 `develop`의 다음 분석에서 그 변경의 Issue를 확인한다. 토큰을 지우는 방식으로 우회하지 않는다.
- 자동 분석(Automatic Analysis)은 끈다. CI 분석과 함께 켜 두면 분석이 실패한다.

### 9.4 Code Convention

- Java 코드는 **NAVER HackDay Java Convention**(<https://naver.github.io/hackday-conventions-java/>)을 따른다.
- `config/checkstyle/naver-checkstyle.xml`로 검사한다. 심각도가 warning이라 빌드는 멈추지 않는다. 경고는 로컬 `build/reports/checkstyle/`과 CI 로그에서 확인하고 리뷰에서 지적한다. 결과를 SonarCloud로 보내지 않는다: 외부 이슈는 심각도가 고정이라, Major로 들어오면 Gate `hakro`의 신규 Major 0건 조건에 스타일 경고가 걸려 PR이 막힐 수 있다.
- 들여쓰기는 **공백 4칸**이다. NAVER 규칙 중 `[indentation-tab]`(탭 들여쓰기)만 예외로 따르지 않는다. 계획 코드가 모두 공백이고, Spring Initializr가 만든 파일의 탭도 공백으로 바꾼다. 원본 Checkstyle 설정은 탭을 검사하지 않으므로 `FileTabCharacter`를 추가해 탭이 든 파일을 경고한다. SonarCloud Sonar way도 탭 규칙(`java:S105`)이 꺼져 있어 이 경고가 유일한 검사다.
- 줄바꿈은 LF다(NAVER `[newline-lf]`). Windows의 `core.autocrlf`가 작업 트리를 CRLF로 바꾸면 로컬 `check`에서 모든 줄이 경고되므로, `.gitattributes`의 `* text=auto eol=lf`로 작업 트리도 LF로 맞춘다. `*.bat`만 CRLF다.
- 한 줄 최대 120자.
- 요청·응답 DTO의 위치:
  - 엔드포인트 하나에서만 쓰고 필드가 몇 개뿐이면 컨트롤러 안에 중첩 record로 둘 수 있다(예: `HealthController.HealthResponse`).
  - 계약 record, 다른 클래스(서비스·다른 컨트롤러·fixture 테스트)도 쓰는 DTO, 중첩 구조가 있는 DTO는 별도 파일로 둔다.
  - 중첩 record라도 이름은 저장소 전체에서 겹치지 않게 짓는다(`Response`, `Request` 금지). springdoc은 스키마 이름에 클래스의 짧은 이름만 써서, 이름이 같으면 Swagger 문서에서 한쪽 스키마가 다른 쪽을 덮어쓴다.

---

## 10. 계약 변경

계약은 두 종류다.

| 계약 | 위치 | 소유(승인) |
|---|---|---|
| ① 업로드→졸업요건 `Transcript` | `transcript.contract` + fixture | A |
| ② 졸업요건→후보 `GraduationStatus` | `graduation.contract` + fixture | A |
| ③ 후보→점수 `Candidate` 등 | `recommend.contract` + fixture | B |
| ④ 점수→설명·저장 `Recommendation(s)` | `recommend.contract` + fixture | B |
| 앱 API(요청·응답·오류 `code`) | OpenAPI(Swagger), 12/30 프론트 전달 이후 고정 | 그 엔드포인트의 패키지 담당 |

절차:

```text
변경 필요
↓
Issue에 contract Label + 변경 제안(무엇을, 왜, 소비자 영향)
↓
소유자 승인 (소유자가 아닌 쪽이 제안한 경우)
↓
같은 PR에서: record·fixture → 소비자 fixture 테스트 → 구현 → 스펙 §4·§5.6
↓
API 변경이면 프론트에 변경 내역 공유
```

---

## 11. 학로 불변식

다음을 어기는 코드는 Merge하지 않는다. PR 템플릿 체크리스트와 같다.

1. 다른 패키지의 엔티티·리포지토리를 직접 쓰지 않는다. 공개 서비스와 record만 쓴다(ADR-002 §8, ArchUnit이 검사).
2. 학생 데이터를 바꾸는 트랜잭션은 **학생 행 → 추천 실행 행** 순서로 잠근다(ADR-002 §8 잠금 순서).
3. 추천 결과에 영향을 주는 쓰기는 정규화한 값이 실제로 바뀔 때만 `input_version`을 올린다(ADR-002 §8 입력 버전).
4. OTP 코드, 세션 토큰, 이메일을 로그에 남기지 않는다(스펙 §6.3).
5. 스키마는 Flyway로만 바꾸고, **직전 JAR가 새 스키마로도 동작**해야 한다(ADR-002 §3 마이그레이션 규칙).
6. 새 설정 키는 추가만 하고 기본값을 둔다(ADR-002 §3 설정 규칙).
7. 오류 응답은 `ProblemDetail` + `code` + `errors[]` 형식을 쓴다(스펙 §4.1).

---

## 12. 비밀값과 파일

- `.env`, 키, 토큰은 커밋하지 않는다. `.env.example`만 허용한다.
- CI의 `structure` 작업은 **`.env` 파일 이름만** 검사한다. 코드·YAML 안에 들어간 토큰이나 PEM 파일은 잡지 못하므로, 저장소 설정에서 **Secret scanning과 Push protection**을 켠다(공개 저장소는 무료).
- `SONAR_TOKEN`, AWS 자격 증명 등은 GitHub Actions Secrets에 둔다.
- Actions는 서드파티 액션을 커밋 SHA로 고정하고, 버전은 주석으로 남긴다(ADR-002 §1). GitHub가 만든 `actions/*`는 메이저 태그를 쓴다.

---

## 13. 전체 예시

```text
Issue    #7 [FEAT] 추천 점수 계산 (계획 02)   Label feat · Milestone M1 · Assignee B
Branch   feat/7-recommend-scoring (develop에서)
Commit   feat: 공강 점수와 선호 enum 추가
         feat: 꿀교양 점수 추가
         ...
PR       [FEAT] 추천 점수 계산 (계획 02)  base=develop, closes #7
CI       check PASS · Coverage 86% · SonarCloud Quality Gate PASS
Review   A APPROVED
Merge    Create a merge commit → 브랜치 자동 삭제 → Issue #7 자동 Close
```

---

## 14. 최종 원칙

```text
Issue 없는 작업 금지
main / develop 직접 Push 금지
테스트 없는 기능 PR 금지
Review 없는 Merge 금지
CI 실패 PR Merge 금지
계약 임의 변경 금지
```

> **Issue → Branch → Commit → Test → PR → CI → Review → develop Merge → Release PR → main → 배포**
