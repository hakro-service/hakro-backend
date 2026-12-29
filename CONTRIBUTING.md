# 학로 백엔드 기여 가이드

기준 문서는 [docs/conventions/git-collaboration.md](docs/conventions/git-collaboration.md)입니다. 이 파일은 그 요약이고, 둘이 어긋나면 기준 문서를 따릅니다.

## 기준 문서 우선순위

스펙 [docs/specs/2026-12-26-hakro-backend-design.md](docs/specs/2026-12-26-hakro-backend-design.md) → ADR([001](docs/adr/001-tech-stack.md), [002](docs/adr/002-deployment-and-components.md), [003](docs/adr/003-collaboration-and-quality-gate.md)) → 구현 계획([docs/superpowers/plans/](docs/superpowers/plans/)) 순입니다.

## 담당

| | 패키지 | 계획 |
|---|---|---|
| A | common, catalog, student, auth, transcript, graduation | 01, 03~07 |
| B | recommend, explain, account, infra/.github | 02, 08~11, 13 |
| 공통 | 각자 패키지의 가짜 응답·Swagger, 운영 훈련 | 12, 14 |

계약 record는 그 record를 가진 패키지 담당이 변경을 승인합니다.

## 흐름

1. Issue를 만듭니다. 템플릿을 쓰고 Label, Milestone, Project, Assignee를 지정합니다.
2. `develop`에서 `{type}/{issue}-{설명}` 브랜치를 만듭니다. 예: `feat/7-recommend-scoring`
3. 커밋은 `type: subject` 형식(scope 없음, 50자 이내)으로 남깁니다.
4. Push 전에 `./gradlew check`를 통과시키고, 자기 교정 커밋은 정리합니다.
5. PR(base = `develop`) 제목은 `[TYPE] 작업 요약`이고, 템플릿을 채웁니다. 본문의 `closes #번호`로 Issue가 연결됩니다.
6. CI(`check` + SonarCloud Quality Gate) 통과와 상대 팀원 승인 후 **Merge commit**으로 Merge합니다. Squash와 Rebase는 꺼져 있습니다.
7. Merge되면 브랜치는 자동으로 지워지고 Issue는 자동으로 닫힙니다. hotfix(base = `main`)만 Issue를 직접 Close합니다.
8. 배포는 `develop → main` Release PR로 합니다.

## 품질 게이트

- `./gradlew check`: 테스트, Checkstyle(NAVER, warning), JaCoCo LINE 80%, 테스트 존재 검사.
- Coverage 제외: `*Application`, `*Config`, `web/stub`(가짜 응답). 늘리려면 상대 팀원과 합의합니다.
- SonarCloud(OSS 플랜) Quality Gate `hakro`: Sonar way + 신규 Major 이상 Issue 0건. `SONAR_TOKEN`이 없으면 CI가 실패합니다.

## 로컬 준비

- Docker Desktop이 실행 중이어야 합니다(Testcontainers).
- Gradle 9 실행에는 JDK 17 이상이 필요합니다(`JAVA_HOME`). 컴파일용 JDK 25는 Gradle 툴체인이 내려받습니다.
