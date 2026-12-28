plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    jacoco
    checkstyle
    id("org.sonarqube") version "7.6.0.18749"
}

group = "kr.hakro"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
    implementation("org.jspecify:jspecify:1.0.0")
    testImplementation("com.tngtech.archunit:archunit:1.5.1")
}

tasks.withType<Test> {
    useJUnitPlatform()
    systemProperty("user.timezone", "UTC")

    // Windows 사용자 이름이 한글이면 기본 java.io.tmpdir가 C:\Users\<한글>\AppData\Local\Temp가 된다.
    // byte-buddy가 그 경로에 에이전트 jar를 만들다 실패해 Mockito가 죽고, Spring Boot는 mock을 쓰지 않는
    // 통합 테스트에서도 Mockito를 초기화하므로 통합 테스트 전체가 실행되지 않는다(FinGuard에서 확인).
    // 테스트 JVM의 임시 디렉터리를 프로젝트 안(ASCII 경로)으로 고정한다.
    val testTmpDir = layout.buildDirectory.dir("tmp/test-jvm").get().asFile
    doFirst { testTmpDir.mkdirs() }
    systemProperty("java.io.tmpdir", testTmpDir.absolutePath)

    // 테스트 JVM은 Gradle의 file.encoding을 물려받지 않아 한글 단언 메시지가 리포트에서 깨진다.
    defaultCharacterEncoding = "UTF-8"
}

// docs/conventions/git-collaboration.md §9.1 Coverage 제외 대상. 늘리려면 상대 팀원과 합의하고 그 표도 고친다.
val coverageExclusions = listOf(
    "**/*Application.class",
    "**/*Config.class",
    "**/*Config$*.class",   // 중첩 클래스. SonarCloud는 파일 단위로 빼므로 범위를 맞춘다
    "**/web/stub/**",
)
// SonarCloud·enforceTestPresence용 소스 패턴. 중첩 클래스 패턴은 소스 파일에 대응하지 않으므로 뺀다.
val coverageSourceExclusions = listOf(
    "**/*Application.java",
    "**/*Config.java",
    "**/web/stub/**",
)

jacoco {
    toolVersion = "0.8.16"   // Java 25 공식 지원은 0.8.14부터
}

// §9.4 NAVER Java Convention. severity가 warning이라 빌드를 멈추지 않는다.
// SonarCloud로는 보내지 않는다: 외부 이슈 심각도가 고정이라 Gate의 신규 Major 0 조건에 스타일 경고가 걸릴 수 있다.
checkstyle {
    toolVersion = "14.5.0"   // Java 25 문법 파싱
    configFile = file("config/checkstyle/naver-checkstyle.xml")
    configProperties = mapOf(
        "suppressionFile" to file("config/checkstyle/naver-checkstyle-suppressions.xml").absolutePath,
    )
}

tasks.named<Test>("test") {
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)   // SonarCloud가 읽는 형식
        html.required.set(true)
    }
    classDirectories.setFrom(files(classDirectories.files.map { fileTree(it) { exclude(coverageExclusions) } }))
}

// §9.1 LINE 80% 미만이면 check 실패 → PR Merge 불가.
tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(files(classDirectories.files.map { fileTree(it) { exclude(coverageExclusions) } }))
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

// §9.2 테스트 소스가 없으면 test가 NO-SOURCE, Coverage 검사가 SKIPPED로 통과한다. 그 경로를 막는다.
val enforceTestPresence = tasks.register("enforceTestPresence") {
    group = "verification"
    description = "Coverage 대상 production 코드가 있는데 테스트 소스가 없으면 실패한다."
    val coveredMainSources = sourceSets["main"].allJava.matching { exclude(coverageSourceExclusions) }
    val testSources = sourceSets["test"].allJava
    inputs.files(coveredMainSources, testSources)
    doLast {
        if (!coveredMainSources.isEmpty && testSources.isEmpty) {
            throw GradleException("Coverage 대상 코드가 있으나 테스트 소스가 없습니다(협업 규칙 §9.2).")
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification, enforceTestPresence)
}

// §9.3 SonarCloud. 키는 2026-12-27 SonarCloud API로 확인한 값이다.
sonar {
    properties {
        property("sonar.projectKey", "hakro-service_hakro-backend")
        property("sonar.organization", "hakro-service")
        property("sonar.host.url", "https://sonarcloud.io")
        property(
            "sonar.coverage.jacoco.xmlReportPaths",
            layout.buildDirectory.file("reports/jacoco/test/jacocoTestReport.xml").get().asFile.path,
        )
        property("sonar.coverage.exclusions", coverageSourceExclusions.joinToString(","))
    }
}
