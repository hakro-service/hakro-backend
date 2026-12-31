# ADR-003. 협업 규칙과 품질 게이트

- 상태: 채택 (2026-12-27, Codex 리뷰 13건 반영)
- 날짜: 2026-12-27
- 결정자: 학로 백엔드 (2명, 사용자 = B)
- 관련: ADR-001(Java 25·Gradle), ADR-002 §3(main에서만 배포)·§8(패키지·계약 소유), 규칙 본문 [docs/conventions/git-collaboration.md](../conventions/git-collaboration.md)
- 출처: FinGuard 저장소(`C:\FinGaurd\finguard`)의 `docs/08-git-collaboration-convention.md`, `CONTRIBUTING.md`, `.github/`, `build.gradle.kts`

## 문제 정의

12/28부터 1/6까지 10일 동안 2명이 14개 계획을 병렬로 Merge한다(로드맵 기준 약 19인일, 가정). 이때 두 가지가 깨질 수 있다.

1. **통합**: 계약 4개를 경계로 A·B가 동시에 작업하므로, 서로의 변경이 리뷰 없이 들어오거나 계약이 말없이 바뀌면 1/3 연결 시점에 한꺼번에 터진다.
2. **품질**: 리뷰어가 1명뿐이라 사람이 놓치는 결함(테스트 누락, 버그 패턴)을 기계가 대신 잡아야 한다.

## MECE 축

| 축 | 질문 |
|---|---|
| ① 변경 흐름 | 브랜치를 몇 개 두고, 어디로 Merge하며, 언제 배포하는가 |
| ② 변경 단위·이력 | Issue·커밋·PR의 크기, Merge 방식 |
| ③ 자동 검증 | 테스트·커버리지·정적 분석을 어디서, 어떤 기준으로 강제하는가 |
| ④ 계약 | 패키지 사이 계약과 앱 API의 변경 절차 |
| ⑤ 운영 비용 | 위 규칙을 유지하는 데 드는 시간·돈·서버 |

## 로직 트리

| 축 | 병목 | 영향받는 자원 | 후보 |
|---|---|---|---|
| ① | 배포 브랜치와 통합 브랜치가 같으면, 미완성 기능이 섞인 상태로 배포된다 | 운영 안정성(심사 중 서비스 유지) | (a) main 하나 (b) main + develop (c) 기능 플래그 |
| ② | 큰 PR은 리뷰가 늦어지고, 회귀를 찾기 어렵다 | 리뷰어 시간, bisect 정밀도 | Merge commit / Squash / Rebase |
| ③ | 사람이 1명뿐이라 리뷰 누락 | 결함 유입 | JaCoCo 강제, Checkstyle, SonarCloud, SonarQube 직접 설치 |
| ④ | 계약이 말없이 바뀜 | 1/3 연결 일정 | 소유자 승인 + fixture 테스트(ADR-002 §8 규칙 4) |
| ⑤ | 분석 서버·CI 시간 | 메모리, 비용, 일정 | 관리형 서비스 vs 직접 운영 |

## 숫자

| 항목 | 값 | 구분 |
|---|---|---|
| 운영 서버 메모리 | 1GB(t3.micro) | 측정(ADR-001) |
| SonarQube 서버 최소 메모리 | 2GB 이상 + Elasticsearch | 공식 요구 사항 |
| SonarCloud 비용 | OSS 플랜 무료(공개 저장소 + OSI 라이선스) | 확인(저장소 `hakro-service/hakro-backend`는 public, 라이선스는 MIT로 추가) |
| SonarCloud 일반 Free 플랜 | `main`과 `main` 대상 PR만 분석, 직접 만든 Gate 불가 | 공식 문서(플랜 비교) |
| SonarCloud OSS 플랜 | 브랜치·PR 분석 무제한, 직접 만든 Gate 가능 | 공식 문서(플랜 비교) |
| Quality Gate 대기 기본값 | 300초 → 600초로 늘림 | 공식 문서 |
| Java 25 지원 | SonarCloud 지원, JaCoCo 0.8.14부터 공식 지원, Checkstyle 최신판 파싱 지원, Sonar Gradle 플러그인 7.x는 Gradle 9 지원 | 공식 문서·릴리스 노트(2026-12-27 확인) |
| Release PR 추가 비용 | 1회당 약 10분(리뷰·CI 대기) × 배포 횟수 약 5회 = 약 1시간 | 가정 |
| CI 1회 시간 | 약 5~8분(Testcontainers 포함) | 가정, 계획 01 Task 7에서 측정 |
| 커버리지 80% 달성 가능성 | 계획 01·02가 TDD라 도메인 코드는 80%를 넘을 것으로 봄 | 가정 |

## 결정

| 축 | 선택 | 버린 대안과 이유 |
|---|---|---|
| ① | **main + develop**(FinGuard와 동일), Release PR로 배포 | (a) main 하나: 가볍지만 main에 Merge하면 바로 배포 후보가 되어, 1/3 연결 전 미완성 기능이 섞인다. 심사 중 서비스를 유지해야 하는 상황에서 위험하다. (c) 기능 플래그: 10일 일정에 도입 비용이 크다. 추가 비용은 약 1시간(가정)이라 감당할 수 있다 |
| ② | Issue = 계획 하나(담당이 다르거나 먼저 기다리는 Task는 분리), **Merge commit만**, `type: subject`(scope 없음) | Squash: 계획의 Step 커밋이 하나로 뭉쳐 bisect 단위가 커진다. scope 괄호: FinGuard 규칙과 다르고 담을 정보는 subject로 충분하다 |
| ③ | `./gradlew check` = test + Checkstyle(warning) + **JaCoCo LINE 80%** + enforceTestPresence, 이어서 `bootJar`. CI에서 **SonarCloud(OSS 플랜)** 분석 후 Quality Gate를 기다린다. 토큰이 없으면 CI 실패 | SonarQube 직접 설치: 2GB 이상이 필요해 1GB EC2에 올릴 수 없고, 별도 서버는 비용과 운영 부담만 늘린다. 커버리지 60%에서 시작: 계획이 TDD라 낮출 근거가 없다. Checkstyle 결과를 SonarCloud로 보내기(`sonar.java.checkstyle.reportPaths`): 외부 이슈는 심각도가 고정이라 Major로 들어오면 Gate의 신규 Major 0건 조건에 스타일 경고가 걸려 PR이 막힐 수 있다. Checkstyle은 warning으로 두고 리뷰에서 본다(2026-12-28) |
| ③ 제외 | `*Application`, `*Config`, `web/stub/**` | FinGuard는 `*Application`만 뺐다. 학로는 12/30까지 가짜 응답 컨트롤러(계획 12)가 있고, 곧 지울 코드라 테스트 비용이 아깝다. `*Config`는 빈 조립만 둔다는 규칙을 함께 건다 |
| ③ Gate | Sonar way 복사본 `hakro` + 신규 Major 이상(Blocker·Critical·Major) Issue 0건 | 일반 Free 플랜: `develop` 대상 PR을 분석하지 못해 기능 PR에서 Sonar가 돌지 않는다. Free + Release PR에서만 검사: 문제를 늦게 발견한다. Free + develop 폐지: ① 결정과 충돌한다. OSS 플랜의 대가는 코드를 MIT로 공개하는 것이며 팀이 받아들였다(2026-12-27) |
| ④ | ADR-002 §8 규칙 4를 그대로 쓰고, `contract` Label과 PR 체크리스트로 드러낸다 | — |
| ⑤ | 관리형 서비스(GitHub Actions + SonarCloud), 추가 비용 0원 | — |

## MECE 확인

- 겹침(트레이드오프): ①의 develop은 ⑤의 비용(Release PR)을 늘린다. 이 비용을 받아들이고 운영 안정성을 택했다.
- 실패 경로:
  - SonarCloud가 장애이면 Gate를 통과할 수 없어 Merge가 막힌다. **예외 절차**: 장애가 30분을 넘으면 두 사람이 합의해 그 PR만 Sonar 없이 Merge하고, `sonar-skip` Label·장애 시각·SHA를 남긴다. 토큰을 지우는 방식으로 우회하지 않는다. `check`는 건너뛰지 않는다.
  - 상대 팀원이 리뷰할 수 없으면 Merge가 막힌다. hotfix도 승인이 필요하므로 대안이 아니다. 그동안 코드 배포는 멈추고 ADR-002의 기존 복구 절차(last-good 롤백)만 쓴다.
  - 배포가 품질 게이트를 건너뛰는 경로: 배포 워크플로(계획 13)는 같은 SHA의 `CI / build` 성공 뒤에만 실행한다. CI의 `cancel-in-progress`와 배포의 `deploy-prod`(취소 안 함)는 서로 다른 concurrency 그룹으로 둔다. CI는 PR에서만 낡은 검사를 취소하고 main·develop push는 취소하지 않는다. 연달아 Merge할 때 앞쪽 SHA의 `CI / build`가 취소되면 그 SHA는 배포 조건을 갖추지 못하기 때문이다.
- 빠진 가지: 출시 후 긴급 수정 → hotfix 절차(규칙 §3.3)로 보완했다. 비밀값 유출 → `structure` 워크플로는 `.env` 파일 이름만 막으므로, GitHub Secret scanning·Push protection을 함께 켠다. 결합 오류(두 PR이 옛 base에서 각각 통과) → 보호 규칙에 "up to date"를 건다.

## 재검토 조건

- CI 1회가 15분을 넘으면 통합 테스트를 나눠 병렬로 돌린다.
- 팀이 3명 이상이 되면 CODEOWNERS로 패키지별 리뷰어를 지정한다(지금은 2명이라 상대 팀원이 곧 리뷰어).
- 출시 후 배포가 하루 1회 이상으로 잦아지면 develop을 없애고 main 하나로 단순화하는 것을 검토한다.
- SonarCloud가 Blocker·Critical·Major Issues 지표(Standard 심각도, 화면에 Deprecated 표시)를 없애거나 Gate에서 평가하지 않으면, 조직을 MQR 모드로 바꾸고 같은 뜻의 Blocker·High·Medium Severity Issues 3개 조건으로 옮긴다(대응: Critical↔High, Major↔Medium). 2026-12-27 설정 시점에는 지표가 계산되므로 그대로 둔다.
