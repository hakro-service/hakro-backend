# 계획 02 — 추천 점수(공강·꿀교양·연강·합산·동점 정렬·신입생 다양성) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 후보 조합(`Candidate`)의 점수를 계산하는 `Scorer`와, 점수 상위 결과를 고르는 정렬·상위 K 보관·신입생 분반 다양성 선택기를 순수 함수로 만든다.

**Architecture:** `recommend.score`는 항목별 점수 함수 3개(공강·꿀교양·연강)와 이를 비중으로 합치는 `DefaultScorer`를 둔다. `recommend.select`는 동점 처리 비교자, 크기 제한 보관소(`BoundedTopK`), 신입생 다양성 선택기(`DiversitySelector`)를 둔다. 모두 DB·Spring 없이 동작하고, 숫자는 `@ConfigurationProperties`로 설정값이 된다. 탐색(DFS)은 계획 08이 이 부품을 호출한다.

**Tech Stack:** Java 25, Spring Boot 4.2.1(`@ConfigurationProperties`만), JUnit 6 + AssertJ, JSpecify.

**Spec:** [docs/specs/2026-12-26-hakro-backend-design.md](../../specs/2026-12-26-hakro-backend-design.md) §11 B6(점수식), §6.2 결정 2(상위 3개·신입생 다양성), §5.6 ③④(계약·동점 처리), 결정 P-8. 근거 문서: 노션 "점수 계산 상세 설명: 꿀교양 평점·연강 감점·신입생 분반(제안, 2026-12-27)".

## Global Constraints

- 각 항목 0~100, 합산 = Σ(항목 × 비중) ÷ (계산한 항목의 비중 합). 비중은 중요 순서 1·2·3순위에 4·2·1(설정값)(§11 B6).
- 계산하지 않은 항목은 `null`(꿀교양: 평점 있는 교선 없음, 연강: 기준 NONE)(§4.3).
- 내부 double, 응답 `ScoreDetail.roundedScore()` 정수 반올림, 정렬은 double(결정 P-8).
- 동점 처리: 점수 내림차순 → `|총 학점 − 목표 학점|` 오름차순 → 정렬한 분반 ID 사전순(§5.6 ④).
- 시간 미정 분반(`timeUnknown`)은 공강·연강 계산에서 뺀다(§6.2 결정 1).
- 공강 요일은 월~금만(S06). 토요일 수업은 공강에 영향 없음, 연강에는 포함.
- 숫자(비중·감점·간격·다양성)는 모두 설정값. 기본값은 노션 제안값.
- 계획 01 Task 5의 계약 record(`Candidate`, `CandidateSection`, `TimeSlot`, `ScoreDetail`)를 그대로 쓴다. 바꾸지 않는다.
- 협업 규칙은 [docs/conventions/git-collaboration.md](../../conventions/git-collaboration.md)를 따른다. 작업 브랜치 `feat/<issue>-recommend-scoring`(계획 01 Task 5 Merge 후 `develop`에서 생성), 커밋은 `type: subject`(scope 없음).

## 사전 조건

- 계획 01 완료(특히 Task 5 계약 record).
- 학교 쉬는 시간 확인 전이므로 `score.consecutive.max-gap-minutes` 기본값은 제안값 10이다. 15분 격자에서는 간격 0분만 이어진다(스펙 §9-14). 확인되면 설정값만 바꾼다.

## 파일 구조

```
src/main/java/kr/hakro/common/preference/
  Criterion.java              # FREE_DAY, HONEY, CONSECUTIVE (student 설정 저장도 이 enum을 쓴다)
  ConsecutiveMode.java        # NONE, AVOID_4_5H(270분), AVOID_6H(360분)
src/main/java/kr/hakro/recommend/score/
  ScoreContext.java           # 실행 1회의 학생 선호(중요 순서·공강 희망 요일·연강 기준)
  FreeDayScore.java
  HoneyFormula.java
  HoneyScore.java
  ConsecutiveScore.java
  ScoreProperties.java        # @ConfigurationProperties("score")
  PartialCandidate.java
  Scorer.java                 # 스펙 §5.6 인터페이스
  DefaultScorer.java
src/main/java/kr/hakro/recommend/select/
  ScoredCandidate.java
  CandidateOrdering.java
  BoundedTopK.java
  DiversityProperties.java    # @ConfigurationProperties("recommend.diversity")
  DiversitySelector.java
src/main/java/kr/hakro/recommend/RecommendConfig.java   # 설정 record 등록
src/test/java/kr/hakro/recommend/TestSections.java      # 테스트용 분반·조합 생성 도우미
src/test/java/kr/hakro/recommend/score/{ScoreContextTest, FreeDayScoreTest, HoneyScoreTest, ConsecutiveScoreTest, DefaultScorerTest, ScorePropertiesTest}.java
src/test/java/kr/hakro/recommend/select/{CandidateOrderingTest, BoundedTopKTest, DiversitySelectorTest}.java
```

---

### Task 1: 선호 enum, ScoreContext, 공강 점수

**Files:**
- Create: `src/main/java/kr/hakro/common/preference/Criterion.java`, `ConsecutiveMode.java`, `src/main/java/kr/hakro/recommend/score/ScoreContext.java`, `FreeDayScore.java`
- Create(test 도우미): `src/test/java/kr/hakro/recommend/TestSections.java`
- Test: `src/test/java/kr/hakro/recommend/score/ScoreContextTest.java`, `FreeDayScoreTest.java`

**Interfaces:**
- Consumes: 계획 01 Task 5 — `Candidate(List<CandidateSection>, int, List<CandidateWarning>)`, `CandidateSection(long sectionId, long courseId, String courseName, int credit, CourseCategory category, SectionRole role, List<TimeSlot> times, boolean timeUnknown, @Nullable Double etaRating, boolean autoAssigned, boolean singleSection, List<CandidateTag> tags)`, `TimeSlot(DayOfWeek, int, int)`
- Produces:
  - `enum Criterion { FREE_DAY, HONEY, CONSECUTIVE }`
  - `enum ConsecutiveMode { NONE, AVOID_4_5H, AVOID_6H }` + `int thresholdMinutes()`(270, 360, NONE은 0)
  - `record ScoreContext(List<Criterion> order, Set<DayOfWeek> desiredFreeDays, ConsecutiveMode consecutiveMode)`
  - `FreeDayScore.compute(Candidate c, Set<DayOfWeek> desiredFreeDays) → double`
  - 테스트 도우미 `TestSections.slot(DayOfWeek, "09:00", "10:15")`, `TestSections.section(long id, CourseCategory, int credit, Double rating, TimeSlot...)`, `TestSections.timeUnknown(long id, int credit)`, `TestSections.selectable(long id, long courseId)`, `TestSections.autoAssigned(long id, long courseId)`, `TestSections.single(long id, long courseId)`, `TestSections.candidate(CandidateSection...)`

- [ ] **Step 1: 브랜치와 테스트 도우미 작성**

```bash
git checkout develop && git pull origin develop && git checkout -b feat/<issue>-recommend-scoring
```

`src/test/java/kr/hakro/recommend/TestSections.java`:

```java
package kr.hakro.recommend;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import kr.hakro.common.course.CourseCategory;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import kr.hakro.recommend.contract.SectionRole;
import kr.hakro.recommend.contract.TimeSlot;
import org.jspecify.annotations.Nullable;

/** 점수·선택 테스트용 분반과 조합 생성 도우미. */
public final class TestSections {

    private TestSections() {}

    public static TimeSlot slot(DayOfWeek day, String start, String end) {
        return new TimeSlot(day, minutes(start), minutes(end));
    }

    private static int minutes(String hhmm) {
        LocalTime t = LocalTime.parse(hhmm);
        return t.getHour() * 60 + t.getMinute();
    }

    public static CandidateSection section(long id, CourseCategory category, int credit, @Nullable Double rating, TimeSlot... times) {
        return new CandidateSection(id, id, "과목" + id, credit, category, SectionRole.SCORED,
                List.of(times), false, rating, false, false, List.of());
    }

    public static CandidateSection timeUnknown(long id, int credit) {
        return new CandidateSection(id, id, "시간미정" + id, credit, CourseCategory.GE_ELECTIVE, SectionRole.SCORED,
                List.of(), true, null, false, false, List.of());
    }

    /** 분반을 고를 수 있는 과목의 분반(다양성 계산 대상). */
    public static CandidateSection selectable(long sectionId, long courseId) {
        return new CandidateSection(sectionId, courseId, "과목" + courseId, 3, CourseCategory.GE_ELECTIVE, SectionRole.SCORED,
                List.of(), true, null, false, false, List.of());
    }

    /** 자동 배정 과목(채플 등)의 분반. 다양성 계산에서 제외. */
    public static CandidateSection autoAssigned(long sectionId, long courseId) {
        return new CandidateSection(sectionId, courseId, "자동배정" + courseId, 0, CourseCategory.GE_REQUIRED, SectionRole.FIXED,
                List.of(), true, null, true, false, List.of());
    }

    /** 이번 학기 분반이 1개뿐인 과목의 분반. 다양성 계산에서 제외. */
    public static CandidateSection single(long sectionId, long courseId) {
        return new CandidateSection(sectionId, courseId, "단일분반" + courseId, 3, CourseCategory.MAJOR_REQUIRED, SectionRole.REQUIRED,
                List.of(), true, null, false, true, List.of());
    }

    public static Candidate candidate(CandidateSection... sections) {
        List<CandidateSection> list = List.of(sections);
        int total = list.stream().mapToInt(CandidateSection::credit).sum();
        return new Candidate(list, total, List.of());
    }
}
```

- [ ] **Step 2: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/score/ScoreContextTest.java`:

```java
package kr.hakro.recommend.score;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Set;
import kr.hakro.common.preference.ConsecutiveMode;
import kr.hakro.common.preference.Criterion;
import org.junit.jupiter.api.Test;

class ScoreContextTest {

    @Test
    void orderMustBeAPermutationOfAllThreeCriteria() {
        assertThatThrownBy(() -> new ScoreContext(List.of(Criterion.FREE_DAY, Criterion.HONEY), Set.of(), ConsecutiveMode.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoreContext(
                        List.of(Criterion.FREE_DAY, Criterion.FREE_DAY, Criterion.HONEY), Set.of(), ConsecutiveMode.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void desiredFreeDaysAreWeekdaysOnly() {
        assertThatThrownBy(() -> new ScoreContext(
                        List.of(Criterion.FREE_DAY, Criterion.HONEY, Criterion.CONSECUTIVE),
                        Set.of(DayOfWeek.SATURDAY), ConsecutiveMode.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

`src/test/java/kr/hakro/recommend/score/FreeDayScoreTest.java`:

```java
package kr.hakro.recommend.score;

import static java.time.DayOfWeek.FRIDAY;
import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.WEDNESDAY;
import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.section;
import static kr.hakro.recommend.TestSections.slot;
import static kr.hakro.recommend.TestSections.timeUnknown;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import kr.hakro.common.course.CourseCategory;
import kr.hakro.recommend.contract.Candidate;
import org.junit.jupiter.api.Test;

/** §11 B6 공강: 희망 요일이 있으면 그중 공강이 된 비율, 없으면 공강 일수 / 5. */
class FreeDayScoreTest {

    static final Candidate MON_WED = candidate(
            section(1, CourseCategory.MAJOR_REQUIRED, 3, null, slot(MONDAY, "09:00", "10:15")),
            section(2, CourseCategory.MAJOR_REQUIRED, 3, null, slot(WEDNESDAY, "09:00", "10:15")));

    @Test
    void withoutDesiredDays_countsFreeWeekdaysOutOfFive() {
        assertThat(FreeDayScore.compute(MON_WED, Set.of())).isEqualTo(60.0);
    }

    @Test
    void withDesiredDays_countsDesiredDaysThatStayFree() {
        assertThat(FreeDayScore.compute(MON_WED, Set.of(FRIDAY))).isEqualTo(100.0);
        assertThat(FreeDayScore.compute(MON_WED, Set.of(MONDAY))).isEqualTo(0.0);
        assertThat(FreeDayScore.compute(MON_WED, Set.of(MONDAY, FRIDAY))).isEqualTo(50.0);
    }

    @Test
    void saturdayClassesDoNotAffectFreeDays() {
        Candidate saturdayOnly = candidate(section(1, CourseCategory.GE_ELECTIVE, 3, null, slot(SATURDAY, "09:00", "12:00")));
        assertThat(FreeDayScore.compute(saturdayOnly, Set.of())).isEqualTo(100.0);
    }

    @Test
    void timeUnknownSectionsAreIgnored() {
        Candidate c = candidate(timeUnknown(1, 3), section(2, CourseCategory.GE_ELECTIVE, 3, null, slot(MONDAY, "09:00", "10:15")));
        assertThat(FreeDayScore.compute(c, Set.of())).isEqualTo(80.0);
    }
}
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.ScoreContextTest" --tests "kr.hakro.recommend.score.FreeDayScoreTest"`
Expected: FAIL — 컴파일 오류 `package kr.hakro.common.preference does not exist`

- [ ] **Step 4: 구현**

`src/main/java/kr/hakro/common/preference/Criterion.java`:

```java
package kr.hakro.common.preference;

/** 시간표 중요 순서 항목(S06). 학생 설정 저장과 추천 점수가 같은 enum을 쓴다. */
public enum Criterion { FREE_DAY, HONEY, CONSECUTIVE }
```

`src/main/java/kr/hakro/common/preference/ConsecutiveMode.java`:

```java
package kr.hakro.common.preference;

/** 연강 기준(S06). NONE이면 연강 항목을 점수에서 제외한다(§11 B1). */
public enum ConsecutiveMode {
    NONE(0),
    AVOID_4_5H(270),
    AVOID_6H(360);

    private final int thresholdMinutes;

    ConsecutiveMode(int thresholdMinutes) {
        this.thresholdMinutes = thresholdMinutes;
    }

    public int thresholdMinutes() {
        return thresholdMinutes;
    }
}
```

`src/main/java/kr/hakro/recommend/score/ScoreContext.java`:

```java
package kr.hakro.recommend.score;

import java.time.DayOfWeek;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import kr.hakro.common.preference.ConsecutiveMode;
import kr.hakro.common.preference.Criterion;

/** 추천 실행 1회의 학생 선호. order는 1·2·3순위. desiredFreeDays는 월~금 중 0개 이상(S06). */
public record ScoreContext(List<Criterion> order, Set<DayOfWeek> desiredFreeDays, ConsecutiveMode consecutiveMode) {

    private static final Set<DayOfWeek> WEEKDAYS = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

    public ScoreContext {
        order = List.copyOf(order);
        desiredFreeDays = Set.copyOf(desiredFreeDays);
        if (order.size() != 3 || EnumSet.copyOf(order).size() != 3) {
            throw new IllegalArgumentException("order must be a permutation of FREE_DAY, HONEY, CONSECUTIVE: " + order);
        }
        if (!WEEKDAYS.containsAll(desiredFreeDays)) {
            throw new IllegalArgumentException("desired free days must be Monday..Friday: " + desiredFreeDays);
        }
    }
}
```

`src/main/java/kr/hakro/recommend/score/FreeDayScore.java`:

```java
package kr.hakro.recommend.score;

import java.time.DayOfWeek;
import java.util.EnumSet;
import java.util.Set;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import kr.hakro.recommend.contract.TimeSlot;

/** 공강 점수(§11 B6). 토요일과 시간 미정 분반은 보지 않는다. */
public final class FreeDayScore {

    private static final Set<DayOfWeek> WEEKDAYS = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

    private FreeDayScore() {}

    public static double compute(Candidate candidate, Set<DayOfWeek> desiredFreeDays) {
        Set<DayOfWeek> classDays = EnumSet.noneOf(DayOfWeek.class);
        for (CandidateSection section : candidate.sections()) {
            for (TimeSlot slot : section.times()) {
                if (WEEKDAYS.contains(slot.day())) {
                    classDays.add(slot.day());
                }
            }
        }
        if (desiredFreeDays.isEmpty()) {
            return (WEEKDAYS.size() - classDays.size()) * 100.0 / WEEKDAYS.size();
        }
        long kept = desiredFreeDays.stream().filter(d -> !classDays.contains(d)).count();
        return kept * 100.0 / desiredFreeDays.size();
    }
}
```

- [ ] **Step 5: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.ScoreContextTest" --tests "kr.hakro.recommend.score.FreeDayScoreTest"`
Expected: PASS(6 tests)

- [ ] **Step 6: Commit**

```bash
git add src/main/java/kr/hakro/common/preference src/main/java/kr/hakro/recommend/score src/test/java/kr/hakro/recommend
git commit -m "feat: 선호 enum, ScoreContext, 공강 점수"
```

---

### Task 2: 꿀교양 점수

노션 제안 1장 + 스펙 §11 B6: 교선 중 평점 있는 분반의 평점을 학점 가중 평균 → 환산식(기본 `평균 ÷ 5 × 100`). 평점 있는 교선이 없으면 `null`.

**Files:**
- Create: `src/main/java/kr/hakro/recommend/score/HoneyFormula.java`, `HoneyScore.java`
- Test: `src/test/java/kr/hakro/recommend/score/HoneyScoreTest.java`

**Interfaces:**
- Consumes: Task 1 `TestSections`
- Produces:
  - `enum HoneyFormula { LINEAR_0_5, SHIFTED_1_5 }` + `double apply(double averageRating)`(0~100으로 자름)
  - `HoneyScore.compute(Candidate c, HoneyFormula formula) → @Nullable Double`

- [ ] **Step 1: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/score/HoneyScoreTest.java`:

```java
package kr.hakro.recommend.score;

import static java.time.DayOfWeek.MONDAY;
import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.section;
import static kr.hakro.recommend.TestSections.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import kr.hakro.common.course.CourseCategory;
import kr.hakro.recommend.contract.Candidate;
import org.junit.jupiter.api.Test;

/** 노션 "점수 계산 상세 설명" 1장, 스펙 §11 B6. */
class HoneyScoreTest {

    @Test
    void notionExample_twoThreeCreditCourses_average4_is80() {
        Candidate c = candidate(
                section(1, CourseCategory.GE_ELECTIVE, 3, 4.5, slot(MONDAY, "09:00", "10:15")),
                section(2, CourseCategory.GE_ELECTIVE, 3, 3.5, slot(MONDAY, "10:30", "11:45")));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isEqualTo(80.0);
    }

    @Test
    void averageIsWeightedByCredit() {
        // (5.0×3 + 2.0×1) / 4 = 4.25 → 85
        Candidate c = candidate(
                section(1, CourseCategory.GE_ELECTIVE, 3, 5.0),
                section(2, CourseCategory.GE_ELECTIVE, 1, 2.0));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isCloseTo(85.0, within(1e-9));
    }

    @Test
    void unratedElectivesAreLeftOutOfTheAverage() {
        Candidate c = candidate(
                section(1, CourseCategory.GE_ELECTIVE, 3, 4.0),
                section(2, CourseCategory.GE_ELECTIVE, 3, null));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isEqualTo(80.0);
    }

    @Test
    void onlyGeneralElectivesCount() {
        Candidate c = candidate(
                section(1, CourseCategory.MAJOR_ELECTIVE, 3, 5.0),
                section(2, CourseCategory.GE_ELECTIVE, 3, 3.0));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isEqualTo(60.0);
    }

    @Test
    void noRatedElective_isNotComputed() {
        Candidate c = candidate(
                section(1, CourseCategory.MAJOR_REQUIRED, 3, 5.0),
                section(2, CourseCategory.GE_ELECTIVE, 3, null));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isNull();
    }

    @Test
    void zeroCreditElectiveHasNoWeight() {
        Candidate c = candidate(section(1, CourseCategory.GE_ELECTIVE, 0, 5.0), section(2, CourseCategory.MAJOR_REQUIRED, 3, null));

        assertThat(HoneyScore.compute(c, HoneyFormula.LINEAR_0_5)).isNull();
    }

    @Test
    void shiftedFormulaSpreadsScoresAndClampsAtZero() {
        assertThat(HoneyFormula.SHIFTED_1_5.apply(4.0)).isEqualTo(75.0);
        assertThat(HoneyFormula.SHIFTED_1_5.apply(5.0)).isEqualTo(100.0);
        assertThat(HoneyFormula.SHIFTED_1_5.apply(0.8)).isEqualTo(0.0);
        assertThat(HoneyFormula.LINEAR_0_5.apply(5.0)).isEqualTo(100.0);
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.HoneyScoreTest"`
Expected: FAIL — 컴파일 오류 `cannot find symbol: class HoneyScore`

- [ ] **Step 3: 구현**

`src/main/java/kr/hakro/recommend/score/HoneyFormula.java`:

```java
package kr.hakro.recommend.score;

/**
 * 평균 평점(0~5) → 0~100 환산(§11 B6).
 * LINEAR_0_5: 평균 ÷ 5 × 100(기본). SHIFTED_1_5: (평균 − 1) ÷ 4 × 100, 평점이 3~5에 몰려 구분이 약할 때.
 */
public enum HoneyFormula {
    LINEAR_0_5 {
        @Override
        double raw(double average) {
            return average / 5.0 * 100.0;
        }
    },
    SHIFTED_1_5 {
        @Override
        double raw(double average) {
            return (average - 1.0) / 4.0 * 100.0;
        }
    };

    abstract double raw(double average);

    public double apply(double averageRating) {
        return Math.max(0.0, Math.min(100.0, raw(averageRating)));
    }
}
```

`src/main/java/kr/hakro/recommend/score/HoneyScore.java`:

```java
package kr.hakro.recommend.score;

import kr.hakro.common.course.CourseCategory;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import org.jspecify.annotations.Nullable;

/**
 * 꿀교양 점수(§11 B6). 교선 중 평점이 있는 분반의 평점을 학점 가중 평균해 환산한다.
 * 평점 없는 분반은 평균에서 빠지고, 평점 있는 교선이 없으면(또는 학점 합이 0이면) null.
 */
public final class HoneyScore {

    private HoneyScore() {}

    public static @Nullable Double compute(Candidate candidate, HoneyFormula formula) {
        double weightedSum = 0.0;
        int creditSum = 0;
        for (CandidateSection section : candidate.sections()) {
            Double rating = section.etaRating();
            if (section.category() == CourseCategory.GE_ELECTIVE && rating != null) {
                weightedSum += rating * section.credit();
                creditSum += section.credit();
            }
        }
        if (creditSum == 0) {
            return null;
        }
        return formula.apply(weightedSum / creditSum);
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.HoneyScoreTest"`
Expected: PASS(7 tests)

- [ ] **Step 5: Commit**

```bash
git add src/main/java/kr/hakro/recommend/score/HoneyFormula.java src/main/java/kr/hakro/recommend/score/HoneyScore.java src/test/java/kr/hakro/recommend/score/HoneyScoreTest.java
git commit -m "feat: 꿀교양 점수(학점 가중 평균, 환산식 설정)"
```

---

### Task 3: 연강 점수

노션 제안 2장 + 스펙 §11 B6: 같은 요일에서 간격이 `maxGapMinutes` 이하인 수업을 한 덩어리로 묶고, 덩어리 길이 ≥ 기준이면(같아도) 연강. 점수 = `max(0, 100 − Σ(perBlock + perHour × 초과 시간))`.

**Files:**
- Create: `src/main/java/kr/hakro/recommend/score/ConsecutiveScore.java`
- Test: `src/test/java/kr/hakro/recommend/score/ConsecutiveScoreTest.java`

**Interfaces:**
- Consumes: Task 1 `ConsecutiveMode`, `TestSections`
- Produces: `ConsecutiveScore.compute(Candidate c, ConsecutiveMode mode, double perBlock, double perHour, int maxGapMinutes) → @Nullable Double`

- [ ] **Step 1: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/score/ConsecutiveScoreTest.java`:

```java
package kr.hakro.recommend.score;

import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.THURSDAY;
import static java.time.DayOfWeek.TUESDAY;
import static java.time.DayOfWeek.WEDNESDAY;
import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.section;
import static kr.hakro.recommend.TestSections.slot;
import static kr.hakro.recommend.TestSections.timeUnknown;
import static org.assertj.core.api.Assertions.assertThat;

import kr.hakro.common.course.CourseCategory;
import kr.hakro.common.preference.ConsecutiveMode;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.TimeSlot;
import org.junit.jupiter.api.Test;

/** 노션 "점수 계산 상세 설명" 2장 기본값: perBlock 25, perHour 10, maxGap 10분. */
class ConsecutiveScoreTest {

    static Double score(Candidate c, ConsecutiveMode mode, int maxGap) {
        return ConsecutiveScore.compute(c, mode, 25.0, 10.0, maxGap);
    }

    static Double score(Candidate c) {
        return score(c, ConsecutiveMode.AVOID_4_5H, 10);
    }

    static Candidate classes(TimeSlot... slots) {
        return candidate(section(1, CourseCategory.MAJOR_REQUIRED, 3, null, slots));
    }

    @Test
    void noLongBlock_is100() {
        assertThat(score(classes(slot(MONDAY, "09:00", "10:15")))).isEqualTo(100.0);
    }

    @Test
    void notionExample_fiveHourBlock_loses30() {
        assertThat(score(classes(slot(MONDAY, "09:00", "14:00")))).isEqualTo(70.0);
    }

    @Test
    void notionExample_twoDays_loses60() {
        // 노션 예시 "두 요일에 있으면 40점"은 남은 점수 40(=100 − 30 × 2)
        assertThat(score(classes(slot(MONDAY, "09:00", "14:00"), slot(TUESDAY, "09:00", "14:00")))).isEqualTo(40.0);
    }

    @Test
    void blockEqualToThreshold_isConsecutive() {
        assertThat(score(classes(slot(MONDAY, "09:00", "13:30")))).isEqualTo(75.0);
    }

    @Test
    void gapWithinMaxGapJoinsBlocks() {
        Candidate c = candidate(
                section(1, CourseCategory.MAJOR_REQUIRED, 3, null, slot(MONDAY, "09:00", "11:15")),
                section(2, CourseCategory.MAJOR_REQUIRED, 3, null, slot(MONDAY, "11:30", "14:00")));

        assertThat(score(c, ConsecutiveMode.AVOID_4_5H, 10)).isEqualTo(100.0);
        assertThat(score(c, ConsecutiveMode.AVOID_4_5H, 15)).isEqualTo(70.0);
    }

    @Test
    void scoreNeverGoesBelowZero() {
        Candidate c = classes(
                slot(MONDAY, "09:00", "16:00"), slot(TUESDAY, "09:00", "16:00"),
                slot(WEDNESDAY, "09:00", "16:00"), slot(THURSDAY, "09:00", "16:00"));

        assertThat(score(c)).isEqualTo(0.0);
    }

    @Test
    void saturdayCounts() {
        assertThat(score(classes(slot(SATURDAY, "09:00", "14:00")))).isEqualTo(70.0);
    }

    @Test
    void sixHourModeUsesLongerThreshold() {
        assertThat(score(classes(slot(MONDAY, "09:00", "14:00")), ConsecutiveMode.AVOID_6H, 10)).isEqualTo(100.0);
        assertThat(score(classes(slot(MONDAY, "09:00", "15:30")), ConsecutiveMode.AVOID_6H, 10)).isEqualTo(70.0);
    }

    @Test
    void noneMode_isNotComputed() {
        assertThat(score(classes(slot(MONDAY, "09:00", "14:00")), ConsecutiveMode.NONE, 10)).isNull();
    }

    @Test
    void timeUnknownSectionsAreIgnored() {
        assertThat(score(candidate(timeUnknown(1, 3)))).isEqualTo(100.0);
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.ConsecutiveScoreTest"`
Expected: FAIL — 컴파일 오류 `cannot find symbol: class ConsecutiveScore`

- [ ] **Step 3: 구현**

`src/main/java/kr/hakro/recommend/score/ConsecutiveScore.java`:

```java
package kr.hakro.recommend.score;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import kr.hakro.common.preference.ConsecutiveMode;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import kr.hakro.recommend.contract.TimeSlot;
import org.jspecify.annotations.Nullable;

/**
 * 연강 점수(§11 B6). 같은 요일에서 앞 수업 끝과 다음 수업 시작 간격이 maxGapMinutes 이하이면 한 덩어리.
 * 덩어리 길이(첫 시작 ~ 마지막 끝) ≥ 기준이면 연강, 감점 = perBlock + perHour × 초과 시간.
 */
public final class ConsecutiveScore {

    private ConsecutiveScore() {}

    public static @Nullable Double compute(
            Candidate candidate, ConsecutiveMode mode, double perBlock, double perHour, int maxGapMinutes) {
        if (mode == ConsecutiveMode.NONE) {
            return null;
        }
        int threshold = mode.thresholdMinutes();
        double penalty = 0.0;
        for (List<TimeSlot> daySlots : slotsByDay(candidate).values()) {
            daySlots.sort(Comparator.comparingInt(TimeSlot::startMinute));
            int blockStart = daySlots.getFirst().startMinute();
            int blockEnd = daySlots.getFirst().endMinute();
            for (TimeSlot slot : daySlots.subList(1, daySlots.size())) {
                if (slot.startMinute() - blockEnd <= maxGapMinutes) {
                    blockEnd = Math.max(blockEnd, slot.endMinute());
                } else {
                    penalty += blockPenalty(blockEnd - blockStart, threshold, perBlock, perHour);
                    blockStart = slot.startMinute();
                    blockEnd = slot.endMinute();
                }
            }
            penalty += blockPenalty(blockEnd - blockStart, threshold, perBlock, perHour);
        }
        return Math.max(0.0, 100.0 - penalty);
    }

    private static double blockPenalty(int lengthMinutes, int threshold, double perBlock, double perHour) {
        if (lengthMinutes < threshold) {
            return 0.0;
        }
        return perBlock + perHour * (lengthMinutes - threshold) / 60.0;
    }

    private static Map<DayOfWeek, List<TimeSlot>> slotsByDay(Candidate candidate) {
        Map<DayOfWeek, List<TimeSlot>> byDay = new EnumMap<>(DayOfWeek.class);
        for (CandidateSection section : candidate.sections()) {
            for (TimeSlot slot : section.times()) {
                byDay.computeIfAbsent(slot.day(), d -> new ArrayList<>()).add(slot);
            }
        }
        return byDay;
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.ConsecutiveScoreTest"`
Expected: PASS(10 tests)

- [ ] **Step 5: Commit**

```bash
git add src/main/java/kr/hakro/recommend/score/ConsecutiveScore.java src/test/java/kr/hakro/recommend/score/ConsecutiveScoreTest.java
git commit -m "feat: 연강 점수(덩어리 감점, 간격·감점 설정값)"
```

---

### Task 4: 설정값과 합산 Scorer

스펙 §5.6 `Scorer` 인터페이스를 구현한다. `upperBound`는 P1(점수 상한 가지치기, §10)이므로 이번에는 항상 성립하는 상한 100을 돌려준다(가지치기 효과 없음, 정확성은 유지).

**Files:**
- Create: `src/main/java/kr/hakro/recommend/score/ScoreProperties.java`, `PartialCandidate.java`, `Scorer.java`, `DefaultScorer.java`, `src/main/java/kr/hakro/recommend/RecommendConfig.java`
- Modify: `src/main/resources/application.yml`
- Test: `src/test/java/kr/hakro/recommend/score/ScorePropertiesTest.java`, `DefaultScorerTest.java`

**Interfaces:**
- Consumes: Task 1~3의 `ScoreContext`, `FreeDayScore`, `HoneyScore`, `HoneyFormula`, `ConsecutiveScore`
- Produces:
  - `record ScoreProperties(List<Integer> weights, Honey honey, Consecutive consecutive)`, `record Honey(HoneyFormula formula)`, `record Consecutive(double perBlock, double perHour, int maxGapMinutes)` — 접두어 `score`
  - `record PartialCandidate(List<CandidateSection> sections)`
  - `interface Scorer { ScoreDetail score(Candidate full); double upperBound(PartialCandidate partial); }`
  - `new DefaultScorer(ScoreContext context, ScoreProperties properties)` — 실행 1회마다 만든다
  - `RecommendConfig`: `@EnableConfigurationProperties({ScoreProperties.class, DiversityProperties.class})`(DiversityProperties는 Task 6에서 추가)

- [ ] **Step 1: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/score/ScorePropertiesTest.java`:

```java
package kr.hakro.recommend.score;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class ScorePropertiesTest {

    @Configuration
    @EnableConfigurationProperties(ScoreProperties.class)
    static class Config {}

    final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsAreTheNotionProposal() {
        runner.run(ctx -> {
            ScoreProperties p = ctx.getBean(ScoreProperties.class);
            assertThat(p.weights()).containsExactly(4, 2, 1);
            assertThat(p.honey().formula()).isEqualTo(HoneyFormula.LINEAR_0_5);
            assertThat(p.consecutive().perBlock()).isEqualTo(25.0);
            assertThat(p.consecutive().perHour()).isEqualTo(10.0);
            assertThat(p.consecutive().maxGapMinutes()).isEqualTo(10);
        });
    }

    @Test
    void valuesCanBeOverridden() {
        runner.withPropertyValues(
                        "score.weights=5,3,1",
                        "score.honey.formula=SHIFTED_1_5",
                        "score.consecutive.max-gap-minutes=15")
                .run(ctx -> {
                    ScoreProperties p = ctx.getBean(ScoreProperties.class);
                    assertThat(p.weights()).containsExactly(5, 3, 1);
                    assertThat(p.honey().formula()).isEqualTo(HoneyFormula.SHIFTED_1_5);
                    assertThat(p.consecutive().maxGapMinutes()).isEqualTo(15);
                });
    }

    @Test
    void invalidWeightsFailStartup() {
        runner.withPropertyValues("score.weights=4,2").run(ctx -> assertThat(ctx).hasFailed());
    }
}
```

`src/test/java/kr/hakro/recommend/score/DefaultScorerTest.java`:

```java
package kr.hakro.recommend.score;

import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.SATURDAY;
import static java.time.DayOfWeek.WEDNESDAY;
import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.section;
import static kr.hakro.recommend.TestSections.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Set;
import kr.hakro.common.course.CourseCategory;
import kr.hakro.common.preference.ConsecutiveMode;
import kr.hakro.common.preference.Criterion;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.ScoreDetail;
import org.junit.jupiter.api.Test;

/** §11 B6 합산: Σ(항목 × 비중) ÷ 계산한 항목의 비중 합. */
class DefaultScorerTest {

    static final ScoreProperties DEFAULTS = new ScoreProperties(
            List.of(4, 2, 1),
            new ScoreProperties.Honey(HoneyFormula.LINEAR_0_5),
            new ScoreProperties.Consecutive(25.0, 10.0, 10));

    @Test
    void skippedItemIsLeftOutOfTheWeightSum() {
        // 토요일 5시간 전공 수업만: 공강 100(토요일 무관), 꿀교양 null(교선 없음), 연강 70
        Candidate c = candidate(section(1, CourseCategory.MAJOR_REQUIRED, 3, null, slot(SATURDAY, "09:00", "14:00")));
        ScoreContext ctx = new ScoreContext(
                List.of(Criterion.FREE_DAY, Criterion.HONEY, Criterion.CONSECUTIVE), Set.of(), ConsecutiveMode.AVOID_4_5H);

        ScoreDetail detail = new DefaultScorer(ctx, DEFAULTS).score(c);

        assertThat(detail.freeDay()).isEqualTo(100.0);
        assertThat(detail.honey()).isNull();
        assertThat(detail.consecutive()).isEqualTo(70.0);
        assertThat(detail.total()).isEqualTo(94.0); // (100×4 + 70×1) / (4+1)
        assertThat(detail.roundedScore()).isEqualTo(94);
    }

    @Test
    void weightsFollowTheStudentsOrder() {
        // 월·수 교선 2과목(4.5, 3.5): 공강 60, 꿀교양 80, 연강 100
        Candidate c = candidate(
                section(1, CourseCategory.GE_ELECTIVE, 3, 4.5, slot(MONDAY, "09:00", "10:15")),
                section(2, CourseCategory.GE_ELECTIVE, 3, 3.5, slot(WEDNESDAY, "09:00", "10:15")));
        ScoreContext ctx = new ScoreContext(
                List.of(Criterion.CONSECUTIVE, Criterion.FREE_DAY, Criterion.HONEY), Set.of(), ConsecutiveMode.AVOID_4_5H);

        ScoreDetail detail = new DefaultScorer(ctx, DEFAULTS).score(c);

        assertThat(detail.total()).isCloseTo(600.0 / 7.0, within(1e-9)); // (100×4 + 60×2 + 80×1) / 7
        assertThat(detail.roundedScore()).isEqualTo(86);
    }

    @Test
    void noneModeDropsConsecutive() {
        Candidate c = candidate(section(1, CourseCategory.MAJOR_REQUIRED, 3, null, slot(MONDAY, "09:00", "14:00")));
        ScoreContext ctx = new ScoreContext(
                List.of(Criterion.CONSECUTIVE, Criterion.HONEY, Criterion.FREE_DAY), Set.of(), ConsecutiveMode.NONE);

        ScoreDetail detail = new DefaultScorer(ctx, DEFAULTS).score(c);

        assertThat(detail.consecutive()).isNull();
        assertThat(detail.total()).isEqualTo(80.0); // 공강만 계산(월요일 수업 → 4/5)
    }

    @Test
    void upperBoundIsTheMaximumPossibleScore() {
        ScoreContext ctx = new ScoreContext(
                List.of(Criterion.FREE_DAY, Criterion.HONEY, Criterion.CONSECUTIVE), Set.of(), ConsecutiveMode.AVOID_4_5H);

        assertThat(new DefaultScorer(ctx, DEFAULTS).upperBound(new PartialCandidate(List.of()))).isEqualTo(100.0);
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.ScorePropertiesTest" --tests "kr.hakro.recommend.score.DefaultScorerTest"`
Expected: FAIL — 컴파일 오류 `cannot find symbol: class ScoreProperties`

- [ ] **Step 3: 구현**

`src/main/java/kr/hakro/recommend/score/ScoreProperties.java`:

```java
package kr.hakro.recommend.score;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 점수 설정값(§11 B6). 기본값은 노션 "점수 계산 상세 설명" 제안값이며 가상 학생 50명으로 조정한다. */
@ConfigurationProperties("score")
public record ScoreProperties(
        @DefaultValue({"4", "2", "1"}) List<Integer> weights,
        @DefaultValue Honey honey,
        @DefaultValue Consecutive consecutive) {

    public ScoreProperties {
        weights = List.copyOf(weights);
        if (weights.size() != 3 || weights.stream().anyMatch(w -> w <= 0)) {
            throw new IllegalArgumentException("score.weights must be 3 positive integers: " + weights);
        }
    }

    public record Honey(@DefaultValue("LINEAR_0_5") HoneyFormula formula) {}

    public record Consecutive(
            @DefaultValue("25") double perBlock,
            @DefaultValue("10") double perHour,
            @DefaultValue("10") int maxGapMinutes) {

        public Consecutive {
            if (perBlock < 0 || perHour < 0 || maxGapMinutes < 0) {
                throw new IllegalArgumentException("consecutive settings must be >= 0");
            }
        }
    }
}
```

`src/main/java/kr/hakro/recommend/score/PartialCandidate.java`:

```java
package kr.hakro.recommend.score;

import java.util.List;
import kr.hakro.recommend.contract.CandidateSection;

/** 탐색 중인 미완성 조합. 점수 상한 가지치기(P1)에서 쓴다. */
public record PartialCandidate(List<CandidateSection> sections) {
    public PartialCandidate {
        sections = List.copyOf(sections);
    }
}
```

`src/main/java/kr/hakro/recommend/score/Scorer.java`:

```java
package kr.hakro.recommend.score;

import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.ScoreDetail;

/** 스펙 §5.6 ③. 점수 담당은 이것만 구현한다. */
public interface Scorer {

    ScoreDetail score(Candidate full);

    /** partial을 완성해 얻을 수 있는 total의 상한. 상한 < 현재 3등일 때만 자를 수 있다(§6.2). */
    double upperBound(PartialCandidate partial);
}
```

`src/main/java/kr/hakro/recommend/score/DefaultScorer.java`:

```java
package kr.hakro.recommend.score;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import kr.hakro.common.preference.Criterion;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.ScoreDetail;

/** 실행 1회용 Scorer. 중요 순서 i순위 항목에 weights[i]를 곱해 계산한 항목끼리 평균한다(§11 B6). */
public final class DefaultScorer implements Scorer {

    private static final double MAX_SCORE = 100.0;

    private final ScoreContext context;
    private final ScoreProperties properties;
    private final Map<Criterion, Integer> weights = new EnumMap<>(Criterion.class);

    public DefaultScorer(ScoreContext context, ScoreProperties properties) {
        this.context = context;
        this.properties = properties;
        List<Criterion> order = context.order();
        for (int i = 0; i < order.size(); i++) {
            weights.put(order.get(i), properties.weights().get(i));
        }
    }

    @Override
    public ScoreDetail score(Candidate full) {
        double freeDay = FreeDayScore.compute(full, context.desiredFreeDays());
        Double honey = HoneyScore.compute(full, properties.honey().formula());
        ScoreProperties.Consecutive c = properties.consecutive();
        Double consecutive = ConsecutiveScore.compute(
                full, context.consecutiveMode(), c.perBlock(), c.perHour(), c.maxGapMinutes());

        double weighted = 0.0;
        int weightSum = 0;
        for (Criterion criterion : Criterion.values()) {
            Double value = switch (criterion) {
                case FREE_DAY -> freeDay;
                case HONEY -> honey;
                case CONSECUTIVE -> consecutive;
            };
            if (value != null) {
                int w = weights.get(criterion);
                weighted += value * w;
                weightSum += w;
            }
        }
        return new ScoreDetail(freeDay, honey, consecutive, weighted / weightSum);
    }

    /** P1 전까지는 항상 성립하는 상한(만점)을 돌려준다. 가지치기 효과는 없고 결과는 정확하다. */
    @Override
    public double upperBound(PartialCandidate partial) {
        return MAX_SCORE;
    }
}
```

`src/main/java/kr/hakro/recommend/RecommendConfig.java`:

```java
package kr.hakro.recommend;

import kr.hakro.recommend.score.ScoreProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ScoreProperties.class)
class RecommendConfig {}
```

`application.yml` 끝에 추가(기본값을 문서로 남긴다. 값은 record의 `@DefaultValue`와 같다):

```yaml
score:
  weights: [4, 2, 1]            # 중요 순서 1·2·3순위 비중(§11 B6)
  honey:
    formula: LINEAR_0_5         # 또는 SHIFTED_1_5
  consecutive:
    per-block: 25
    per-hour: 10
    max-gap-minutes: 10         # 학교 쉬는 시간 확인 후 확정(스펙 §9-14). 15분 격자에서 10은 간격 0분만 이어짐
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.score.*"`
Expected: PASS(Task 1~4 전부, 30 tests)

- [ ] **Step 5: Commit**

```bash
git add src/main/java/kr/hakro/recommend src/test/java/kr/hakro/recommend/score src/main/resources/application.yml
git commit -m "feat: 설정값과 비중 합산 DefaultScorer"
```

---

### Task 5: 동점 처리 비교자와 상위 K 보관소

탐색(계획 08)은 완성 조합마다 점수를 매겨 이 보관소에 넣는다. 일반 학생은 K=3, 신입생은 K=`poolSize`(Task 6).

**Files:**
- Create: `src/main/java/kr/hakro/recommend/select/ScoredCandidate.java`, `CandidateOrdering.java`, `BoundedTopK.java`
- Test: `src/test/java/kr/hakro/recommend/select/CandidateOrderingTest.java`, `BoundedTopKTest.java`

**Interfaces:**
- Produces:
  - `record ScoredCandidate(Candidate candidate, ScoreDetail detail)`
  - `CandidateOrdering.bestFirst(int targetCredit) → Comparator<ScoredCandidate>`(앞이 더 좋음)
  - `new BoundedTopK<T>(int capacity, Comparator<T> bestFirst)`, `void offer(T)`, `List<T> bestFirstList()`, `@Nullable T worst()`, `boolean isFull()`, `int size()`

- [ ] **Step 1: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/select/CandidateOrderingTest.java`:

```java
package kr.hakro.recommend.select;

import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.section;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.hakro.common.course.CourseCategory;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import kr.hakro.recommend.contract.ScoreDetail;
import org.junit.jupiter.api.Test;

/** §5.6 ④ 동점 처리: 점수 내림차순 → |총 학점 − 목표| 오름차순 → 분반 ID 사전순. */
class CandidateOrderingTest {

    /** 분반마다 3학점. */
    static ScoredCandidate scored(double total, long... sectionIds) {
        CandidateSection[] sections = Arrays.stream(sectionIds)
                .mapToObj(id -> section(id, CourseCategory.GE_ELECTIVE, 3, null))
                .toArray(CandidateSection[]::new);
        Candidate c = candidate(sections);
        return new ScoredCandidate(c, new ScoreDetail(total, null, null, total));
    }

    static List<ScoredCandidate> sorted(int target, ScoredCandidate... items) {
        List<ScoredCandidate> list = new ArrayList<>(List.of(items));
        list.sort(CandidateOrdering.bestFirst(target));
        return list;
    }

    @Test
    void higherScoreFirst() {
        ScoredCandidate low = scored(70.0, 1);
        ScoredCandidate high = scored(90.0, 2);
        assertThat(sorted(3, low, high)).containsExactly(high, low);
    }

    @Test
    void scoresAreComparedBeforeRounding() {
        ScoredCandidate a = scored(82.4, 1);
        ScoredCandidate b = scored(82.6, 2);
        assertThat(sorted(3, a, b)).containsExactly(b, a);
    }

    @Test
    void tieBrokenByDistanceToTargetCredit() {
        ScoredCandidate nine = scored(80.0, 1, 2, 3);  // 9학점
        ScoredCandidate six = scored(80.0, 4, 5);      // 6학점
        assertThat(sorted(6, nine, six)).containsExactly(six, nine);
    }

    @Test
    void finalTieBrokenBySortedSectionIdsLexicographically() {
        ScoredCandidate b = scored(80.0, 9, 2);  // [2, 9]
        ScoredCandidate a = scored(80.0, 3, 1);  // [1, 3]
        assertThat(sorted(6, b, a)).containsExactly(a, b);
    }
}
```

`src/test/java/kr/hakro/recommend/select/BoundedTopKTest.java`:

```java
package kr.hakro.recommend.select;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import org.junit.jupiter.api.Test;

class BoundedTopKTest {

    final Comparator<Integer> largerFirst = Comparator.reverseOrder();

    @Test
    void keepsOnlyTheBestK() {
        BoundedTopK<Integer> top = new BoundedTopK<>(3, largerFirst);
        for (int v : new int[] {5, 1, 9, 7, 3, 8}) {
            top.offer(v);
        }
        assertThat(top.bestFirstList()).containsExactly(9, 8, 7);
        assertThat(top.worst()).isEqualTo(7);
        assertThat(top.isFull()).isTrue();
    }

    @Test
    void underCapacityKeepsEverything() {
        BoundedTopK<Integer> top = new BoundedTopK<>(3, largerFirst);
        top.offer(4);
        assertThat(top.bestFirstList()).containsExactly(4);
        assertThat(top.isFull()).isFalse();
        assertThat(top.size()).isEqualTo(1);
    }

    @Test
    void equalToWorstIsNotAdmittedWhenFull() {
        BoundedTopK<Integer> top = new BoundedTopK<>(2, largerFirst);
        top.offer(5);
        top.offer(3);
        top.offer(3);
        assertThat(top.bestFirstList()).containsExactly(5, 3);
    }

    @Test
    void emptyHasNoWorst() {
        assertThat(new BoundedTopK<Integer>(3, largerFirst).worst()).isNull();
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.select.*"`
Expected: FAIL — 컴파일 오류 `cannot find symbol: class ScoredCandidate`

- [ ] **Step 3: 구현**

`src/main/java/kr/hakro/recommend/select/ScoredCandidate.java`:

```java
package kr.hakro.recommend.select;

import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.ScoreDetail;

public record ScoredCandidate(Candidate candidate, ScoreDetail detail) {}
```

`src/main/java/kr/hakro/recommend/select/CandidateOrdering.java`:

```java
package kr.hakro.recommend.select;

import java.util.Comparator;
import java.util.List;

/** §5.6 ④ 동점 처리. 같은 입력이면 항상 같은 순서(결정성). */
public final class CandidateOrdering {

    private CandidateOrdering() {}

    public static Comparator<ScoredCandidate> bestFirst(int targetCredit) {
        Comparator<ScoredCandidate> byScoreDesc =
                Comparator.comparingDouble((ScoredCandidate s) -> s.detail().total()).reversed();
        return byScoreDesc
                .thenComparingInt(s -> Math.abs(s.candidate().totalCredit() - targetCredit))
                .thenComparing(s -> s.candidate().sortedSectionIds(), CandidateOrdering::lexicographic);
    }

    static int lexicographic(List<Long> a, List<Long> b) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            int cmp = Long.compare(a.get(i), b.get(i));
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(a.size(), b.size());
    }
}
```

`src/main/java/kr/hakro/recommend/select/BoundedTopK.java`:

```java
package kr.hakro.recommend.select;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import org.jspecify.annotations.Nullable;

/** 가장 좋은 capacity개만 보관한다. 꽉 찼을 때 가장 나쁜 것보다 엄격히 좋아야 들어온다. */
public final class BoundedTopK<T> {

    private final int capacity;
    private final Comparator<T> bestFirst;
    private final PriorityQueue<T> worstAtHead;

    public BoundedTopK(int capacity, Comparator<T> bestFirst) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.capacity = capacity;
        this.bestFirst = bestFirst;
        this.worstAtHead = new PriorityQueue<>(bestFirst.reversed());
    }

    public void offer(T item) {
        if (worstAtHead.size() < capacity) {
            worstAtHead.add(item);
        } else if (bestFirst.compare(item, worstAtHead.peek()) < 0) {
            worstAtHead.poll();
            worstAtHead.add(item);
        }
    }

    public List<T> bestFirstList() {
        List<T> list = new ArrayList<>(worstAtHead);
        list.sort(bestFirst);
        return list;
    }

    /** 꽉 찼을 때 점수 상한 가지치기의 기준("현재 3등")이 된다. */
    public @Nullable T worst() {
        return worstAtHead.peek();
    }

    public boolean isFull() {
        return worstAtHead.size() == capacity;
    }

    public int size() {
        return worstAtHead.size();
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.select.*"`
Expected: PASS(8 tests)

- [ ] **Step 5: Commit**

```bash
git add src/main/java/kr/hakro/recommend/select src/test/java/kr/hakro/recommend/select
git commit -m "feat: 동점 처리 비교자와 상위 K 보관소"
```

---

### Task 6: 신입생 분반 다양성 선택기

노션 제안 3장 + 스펙 §6.2: 1등 = 풀 최고점. 2등 = 1등과 `diff ≥ k`인 것 중 최고점, 3등 = 1·2등 모두와 `diff ≥ k`인 것 중 최고점. 없으면 k를 1씩 줄이고, k=1에서도 없으면 분반 ID 집합이 같은 결과만 뺀다. `diff(X, Y)` = X의 선택 가능 분반(자동 배정·단일 분반 제외) 중 Y에 없는 분반 수.

**Files:**
- Create: `src/main/java/kr/hakro/recommend/select/DiversityProperties.java`, `DiversitySelector.java`
- Modify: `src/main/java/kr/hakro/recommend/RecommendConfig.java`, `src/main/resources/application.yml`
- Test: `src/test/java/kr/hakro/recommend/select/DiversitySelectorTest.java`

**Interfaces:**
- Consumes: Task 5 `ScoredCandidate`, Task 1 `TestSections.selectable/autoAssigned/single`
- Produces:
  - `record DiversityProperties(int poolSize, int minDiff)` — 접두어 `recommend.diversity`, 기본 200·2
  - `DiversitySelector.select(List<ScoredCandidate> poolBestFirst, int minDiff) → List<ScoredCandidate>`(최대 3개, 순서 = rank)
  - `DiversitySelector.diff(Candidate x, Candidate y) → int`

- [ ] **Step 1: 실패하는 테스트 작성**

`src/test/java/kr/hakro/recommend/select/DiversitySelectorTest.java`:

```java
package kr.hakro.recommend.select;

import static kr.hakro.recommend.TestSections.autoAssigned;
import static kr.hakro.recommend.TestSections.candidate;
import static kr.hakro.recommend.TestSections.selectable;
import static kr.hakro.recommend.TestSections.single;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;
import kr.hakro.recommend.contract.ScoreDetail;
import org.junit.jupiter.api.Test;

/**
 * 과목 X(분반 x1=11, x2=12), 과목 Y(y1=21, y2=22)는 분반을 고를 수 있다.
 * 과목 Z(z1=31)는 단일 분반, 채플(c1=41, c2=42)은 자동 배정 → 다양성 계산에서 제외.
 */
class DiversitySelectorTest {

    static final CandidateSection X1 = selectable(11, 1), X2 = selectable(12, 1);
    static final CandidateSection Y1 = selectable(21, 2), Y2 = selectable(22, 2);
    static final CandidateSection Z1 = single(31, 3);
    static final CandidateSection C1 = autoAssigned(41, 4), C2 = autoAssigned(42, 4);

    static ScoredCandidate scored(double total, CandidateSection... sections) {
        return new ScoredCandidate(candidate(sections), new ScoreDetail(total, null, null, total));
    }

    static final ScoredCandidate P1 = scored(95, X1, Y1, Z1, C1);
    static final ScoredCandidate P2 = scored(94, X1, Y2, Z1, C1); // P1 대비 Y만 바뀜
    static final ScoredCandidate P3 = scored(90, X2, Y2, Z1, C1); // P1 대비 X·Y 바뀜
    static final ScoredCandidate P4 = scored(85, X2, Y1, Z1, C1); // P1 대비 X만 바뀜

    @Test
    void diffCountsOnlySelectableSectionsMissingFromTheOther() {
        assertThat(DiversitySelector.diff(P3.candidate(), P1.candidate())).isEqualTo(2);
        assertThat(DiversitySelector.diff(P2.candidate(), P1.candidate())).isEqualTo(1);
        Candidate onlyChapelDiffers = candidate(X1, Y1, Z1, C2);
        assertThat(DiversitySelector.diff(onlyChapelDiffers, P1.candidate())).isZero();
    }

    @Test
    void picksSecondWithAtLeastKDifferentSections() {
        List<ScoredCandidate> picked = DiversitySelector.select(List.of(P1, P2, P3, P4), 2);

        assertThat(picked.get(0)).isEqualTo(P1);
        assertThat(picked.get(1)).isEqualTo(P3); // P2는 diff 1이라 건너뜀
    }

    @Test
    void relaxesKWhenNoCandidateSatisfiesIt() {
        // 3등: P1·P3 모두와 diff ≥ 2인 후보 없음 → k=1: P2(P1 대비 y2, P3 대비 x1)
        List<ScoredCandidate> picked = DiversitySelector.select(List.of(P1, P2, P3, P4), 2);

        assertThat(picked).containsExactly(P1, P3, P2);
    }

    @Test
    void fallsBackToExcludingIdenticalSectionSets() {
        ScoredCandidate chapelOnly = scored(93, X1, Y1, Z1, C2);    // diff 0이지만 분반 집합은 다름
        ScoredCandidate duplicate = scored(92, X1, Y1, Z1, C1);     // P1과 분반 집합이 같음

        List<ScoredCandidate> picked = DiversitySelector.select(List.of(P1, chapelOnly, duplicate), 2);

        assertThat(picked).containsExactly(P1, chapelOnly);
    }

    @Test
    void returnsFewerThanThreeWhenPoolIsSmall() {
        assertThat(DiversitySelector.select(List.of(P1), 2)).containsExactly(P1);
        assertThat(DiversitySelector.select(List.of(), 2)).isEmpty();
    }

    @Test
    void minDiffMustBePositive() {
        assertThatThrownBy(() -> DiversitySelector.select(List.of(P1), 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.select.DiversitySelectorTest"`
Expected: FAIL — 컴파일 오류 `cannot find symbol: class DiversitySelector`

- [ ] **Step 3: 구현**

`src/main/java/kr/hakro/recommend/select/DiversityProperties.java`:

```java
package kr.hakro.recommend.select;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 신입생 다양성(§6.2). poolSize·minDiff는 가정값이며 가상 학생 50명으로 조정한다(스펙 §9-15). */
@ConfigurationProperties("recommend.diversity")
public record DiversityProperties(@DefaultValue("200") int poolSize, @DefaultValue("2") int minDiff) {

    public DiversityProperties {
        if (poolSize < 3 || minDiff < 1) {
            throw new IllegalArgumentException("poolSize >= 3 and minDiff >= 1 required");
        }
    }
}
```

`src/main/java/kr/hakro/recommend/select/DiversitySelector.java`:

```java
package kr.hakro.recommend.select;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kr.hakro.recommend.contract.Candidate;
import kr.hakro.recommend.contract.CandidateSection;

/**
 * 신입생 추천 3개의 분반을 서로 최대한 다르게 고른다(§6.2, 노션 제안 3장).
 * 풀 밖의 조합은 보지 않는 근사이며, 풀이 동점 처리 순서로 정렬돼 있으면 결과는 결정적이다.
 */
public final class DiversitySelector {

    private static final int LIMIT = 3;

    private DiversitySelector() {}

    public static List<ScoredCandidate> select(List<ScoredCandidate> poolBestFirst, int minDiff) {
        if (minDiff < 1) {
            throw new IllegalArgumentException("minDiff must be >= 1");
        }
        List<ScoredCandidate> picked = new ArrayList<>();
        if (poolBestFirst.isEmpty()) {
            return picked;
        }
        picked.add(poolBestFirst.getFirst());
        while (picked.size() < LIMIT) {
            ScoredCandidate next = null;
            for (int k = minDiff; k >= 1 && next == null; k--) {
                next = firstWithDiffAtLeast(poolBestFirst, picked, k);
            }
            if (next == null) {
                next = firstWithDistinctSectionSet(poolBestFirst, picked);
            }
            if (next == null) {
                break;
            }
            picked.add(next);
        }
        return picked;
    }

    /** x의 선택 가능 분반(자동 배정·단일 분반 제외) 중 y에 없는 분반 수. */
    public static int diff(Candidate x, Candidate y) {
        Set<Long> ySections = new HashSet<>(y.sortedSectionIds());
        int count = 0;
        for (CandidateSection s : x.sections()) {
            if (!s.autoAssigned() && !s.singleSection() && !ySections.contains(s.sectionId())) {
                count++;
            }
        }
        return count;
    }

    private static ScoredCandidate firstWithDiffAtLeast(List<ScoredCandidate> pool, List<ScoredCandidate> picked, int k) {
        for (ScoredCandidate c : pool) {
            if (picked.contains(c)) {
                continue;
            }
            boolean farEnough = picked.stream().allMatch(p -> diff(c.candidate(), p.candidate()) >= k);
            if (farEnough) {
                return c;
            }
        }
        return null;
    }

    private static ScoredCandidate firstWithDistinctSectionSet(List<ScoredCandidate> pool, List<ScoredCandidate> picked) {
        for (ScoredCandidate c : pool) {
            List<Long> ids = c.candidate().sortedSectionIds();
            boolean distinct = picked.stream().noneMatch(p -> p.candidate().sortedSectionIds().equals(ids));
            if (distinct) {
                return c;
            }
        }
        return null;
    }
}
```

`RecommendConfig.java`를 바꾼다:

```java
package kr.hakro.recommend;

import kr.hakro.recommend.score.ScoreProperties;
import kr.hakro.recommend.select.DiversityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({ScoreProperties.class, DiversityProperties.class})
class RecommendConfig {}
```

`application.yml` 끝에 추가:

```yaml
recommend:
  diversity:
    pool-size: 200   # 신입생 탐색 ②에서 유지할 점수 상위 조합 수(가정)
    min-diff: 2      # 2·3등이 앞 순위와 달라야 하는 선택 가능 분반 수(가정)
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "kr.hakro.recommend.*"`
Expected: PASS(Task 1~6 전부)

- [ ] **Step 5: 전체 테스트(아키텍처 규칙 포함)**

Run: `./gradlew test`
Expected: 모든 테스트 PASS. `ArchitectureTest.commonDependsOnNoFeaturePackage`가 `common.preference`도 검사한다.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/kr/hakro/recommend src/test/java/kr/hakro/recommend/select src/main/resources/application.yml
git commit -m "feat: 신입생 분반 다양성 선택기"
```

---

## 완료 기준

- `./gradlew test` 전체 통과.
- 노션 제안의 예시(꿀교양 80점, 연강 70점, 두 요일 40점)가 테스트로 고정됨.
- 계획 08(엔진 탐색)이 쓸 부품: `new DefaultScorer(ScoreContext, ScoreProperties)`, `BoundedTopK` + `CandidateOrdering.bestFirst(target)`, 신입생이면 `DiversitySelector.select(pool.bestFirstList(), minDiff)`.

## 계획 08로 넘기는 것

- 신입생 판정(1학년 1학기, §11 B4)과 K 선택(일반 3, 신입생 `poolSize`).
- `CandidateSection.autoAssigned`·`singleSection`·`etaRating` 값 채우기(카탈로그 스냅샷에서).
- 점수 상한 가지치기(P1): `upperBound`를 실제 상한으로 바꾸려면 공강·연강이 과목 추가 시 나빠지기만 한다는 증명과 테스트가 먼저다(§11 B6).
