plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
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
