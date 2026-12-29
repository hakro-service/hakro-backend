<!-- Release PR(develop → main)은 포함된 PR 목록, 마이그레이션 여부, 배포 시각만 적고 나머지 항목은 지워도 됩니다. -->

## 관련 Issue

- closes #<!-- issue number -->

## 작업 내용

<!-- 계획의 어느 Task·Step까지 했는지, 무엇을 바꿨는지 적어 주세요. -->

## 변경 이유

<!-- 무엇을 왜 바꿨는지 적어 주세요. -->

## 관련 범위

- 기능 ID·계획: <!-- 예: F-06, 계획 08 Task 2 -->
- 담당 패키지: <!-- common / catalog / student / auth / transcript / graduation / recommend / explain / account / infra -->

## 확인

- [ ] 사이드바 Label, Milestone, Project를 Issue와 같은 값으로 지정했습니다. (자동으로 붙지 않습니다)
- [ ] 위 `closes #번호`로 사이드바 Development에 Issue가 연결된 것을 확인했습니다. (hotfix처럼 base가 `main`이면 직접 연결합니다)
- [ ] `{type}/{issue}-{설명}` 브랜치에서 작업했고, 커밋은 `type: subject` 형식으로 정리했습니다.
- [ ] 로컬에서 `./gradlew check`가 통과했습니다. (Docker 실행 중)
- [ ] 성공 경로와 실패 경로(오류 `code`) 테스트를 추가하거나 갱신했습니다.
- [ ] 계약 record·API를 바꿨다면 `contract` Label을 붙이고 소유자 승인을 받았습니다. (`docs/conventions/git-collaboration.md` §10)
- [ ] 관련 없는 변경은 별도 Issue/PR로 분리했습니다.

## 학로 불변식 (해당 없으면 체크)

- [ ] 다른 패키지의 엔티티·리포지토리를 직접 쓰지 않습니다.
- [ ] 학생 데이터를 바꾸는 트랜잭션은 학생 행 → 추천 실행 행 순서로 잠급니다.
- [ ] 추천 결과에 영향을 주는 쓰기는 값이 실제로 바뀔 때만 `input_version`을 올립니다.
- [ ] OTP 코드, 세션 토큰, 이메일을 로그에 남기지 않습니다.
- [ ] 스키마 변경은 Flyway로만 하고, 직전 JAR가 새 스키마로도 동작합니다.
- [ ] 새 설정 키에 기본값을 두었습니다.

## 리뷰 전 확인

- [ ] 리뷰어가 볼 핵심 파일이나 판단 지점을 적었습니다.
- [ ] SonarCloud Quality Gate를 통과했습니다. (장애 예외로 건너뛰었다면 `sonar-skip` Label과 장애 시각을 남겼습니다)
- [ ] 모든 Review 대화를 해결한 뒤 Merge commit으로 Merge합니다.
- [ ] Merge 후 Issue가 닫혔는지 확인합니다. (base가 `main`이면 직접 Close합니다)

## 테스트 결과

```text
실행한 명령과 결과를 적어 주세요.
```
