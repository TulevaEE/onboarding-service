import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.plugins.quality.Pmd
import org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
import org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED
import org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED
import org.gradle.api.tasks.testing.logging.TestLogEvent.STANDARD_ERROR
import org.gradle.api.tasks.testing.logging.TestLogEvent.STANDARD_OUT
import org.gradle.process.ExecOperations
import javax.inject.Inject

abstract class ExecTask
    @Inject
    constructor(
        @Internal val execOps: ExecOperations,
    ) : DefaultTask()

val xjc = configurations.create("xjc")

buildscript {
    repositories {
        mavenCentral()
        maven("https://plugins.gradle.org/m2/")
    }
}

val springModulithVersion = "2.2.0"

plugins {
    java
    groovy
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.gorylenko.gradle-git-properties") version "4.0.1"
    id("com.diffplug.spotless") version "8.12.0"
    id("io.freefair.lombok") version "9.8.3"
    id("net.ltgt.errorprone") version "5.2.0"
    id("info.solidsoft.pitest") version "1.19.0"
    pmd
    jacoco
}

lombok {
    version = "1.18.48"
}

pmd {
    toolVersion = "7.30.0"
    isConsoleOutput = false
    isIgnoreFailures = true
    ruleSets = listOf()
    ruleSetFiles = files("config/pmd/ruleset.xml")
}

pitest {
    pitestVersion = "1.30.2"
    junit5PluginVersion = "1.2.3"
    addJUnitPlatformLauncher = false
    threads = 4
    outputFormats = listOf("XML", "HTML")
    timestampedReports = false
    exportLineCoverage = true
    targetClasses = ((project.findProperty("pitest.target") as String?) ?: "ee.tuleva.onboarding.*").split(",")
    excludedClasses =
        listOf(
            "ee.tuleva.onboarding.ariregister.generated.*",
            "ee.tuleva.onboarding.banking.iso20022.*",
            "ee.tuleva.onboarding.taxwin.income.generated.*",
        )
    jvmArgs = listOf("-XX:+UseParallelGC")
}

spotless {
    java {
        target("src/*/java/**/*.java", "src/*/groovy/**/*.java")
        removeUnusedImports()
        googleJavaFormat("1.36.1")
        replaceRegex("Remove String Templates", "STR\\.\"\"\"", "\"\"\"")
        replaceRegex("Remove String Templates interpolation", "\\\\\\{([^}]*)\\}", "%s")
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint("1.8.0")
    }
    groovy {
        target("src/*/groovy/**/*.groovy")
        removeSemicolons()
    }
}

gitProperties {
    extProperty = "gitProps" // git properties will be put in a map at project.ext.gitProps
}

apply(from = "./gradle/packaging.gradle.kts")

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

repositories {
    mavenCentral()
    maven("https://jitpack.io")
    maven("https://gitlab.com/api/v4/projects/19948337/packages/maven")
}

dependencies {
    constraints {
        // Transitive security patch: httpclient via lutung
        implementation("org.apache.httpcomponents:httpclient:4.5.14")
    }

    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    compileOnly("org.jspecify:jspecify:1.0.1")
    errorprone("com.google.errorprone:error_prone_core:2.53.0")
    errorprone("com.uber.nullaway:nullaway:0.14.4")

    developmentOnly("org.springframework.boot:spring-boot-devtools")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    implementation("com.nimbusds:nimbus-jose-jwt:10.11")

    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
    implementation("org.springdoc:springdoc-openapi-starter-common:3.2.1")
    implementation("org.springframework.boot:spring-boot-starter-session-jdbc")

    runtimeOnly("org.postgresql:postgresql")

    implementation("io.jsonwebtoken:jjwt-api:0.13.0")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.13.0")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.13.0")

    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-data-jdbc")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("commons-net:commons-net:3.13.0")
    implementation("org.apache.commons:commons-lang3")
    implementation("org.decampo:xirr:1.2")
    implementation("org.eclipse.persistence:org.eclipse.persistence.moxy:5.0.2")
    implementation("jakarta.xml.bind:jakarta.xml.bind-api:4.0.5")
    implementation("org.springframework.boot:spring-boot-starter-web-services")
    testImplementation("org.springframework.ws:spring-ws-test")

    xjc("org.glassfish.jaxb:jaxb-xjc:4.0.9")
    xjc("org.glassfish.jaxb:jaxb-runtime:4.0.9")
    xjc("org.glassfish.jaxb:jaxb-core:4.0.9")
    xjc("org.glassfish.jaxb:codemodel:4.0.9")
    xjc("org.glassfish.jaxb:xsom:4.0.9")
    xjc("io.github.threeten-jaxb:threeten-jaxb-core:2.2.0")

    implementation("io.github.threeten-jaxb:threeten-jaxb-core:2.2.0")

    implementation("ee.sk.smartid:smart-id-java-client:3.3.0") {
        exclude(group = "org.bouncycastle")
    }
    implementation("ee.sk.mid:mid-rest-java-client:1.7") {
        exclude(group = "org.bouncycastle")
    }
    implementation("eu.webeid.security:authtoken-validation:3.2.1")

    implementation("org.digidoc4j:digidoc4j:6.2.0") {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation("org.bouncycastle:bcpkix-jdk18on:1.87")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("org.bouncycastle:bcutil-jdk18on:1.87")
    implementation("org.apache.httpcomponents.client5:httpclient5")

    implementation("io.sentry:sentry-spring-boot-4:8.67.0")
    implementation("io.sentry:sentry-logback:8.67.0")

    // TODO: replace with mailchimp-transactional-api-java
    implementation("com.mandrillapp.wrapper.lutung:lutung:0.0.8")

    implementation("com.github.ErkoRisthein:mailchimp-transactional-api-java:bc3af49c1a")
    implementation("com.github.ErkoRisthein:mailchimp-marketing-api-java:3.0.90-fix3")

    implementation("jakarta.xml.bind:jakarta.xml.bind-api")

    implementation("software.amazon.awssdk:s3:2.59.16")
    implementation("commons-io:commons-io:2.22.0")
    implementation("org.apache.commons:commons-csv:1.14.1")
    // commons-csv references this at compile time (annotation-only, no runtime impact)
    compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
    implementation("org.apache.poi:poi-ooxml:6.0.0")
    implementation("at.datenwort.openhtmltopdf:openhtmltopdf-pdfbox:1.1.4")
    // Pinned to match the PDFBox version openhtmltopdf-pdfbox/digidoc4j already resolve to on
    // runtimeClasspath (verified via `./gradlew dependencies`) — do not let this drift below it.
    implementation("org.apache.pdfbox:pdfbox:3.0.8")

    implementation("net.javacrumbs.shedlock:shedlock-spring:7.12.0")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:7.12.0")

    implementation("org.springframework.modulith:spring-modulith-starter-core")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    // Ahead of Spring Boot's 2.4.240: in that version a check constraint comparing text stops
    // working once the connection that created it closes, and every test context shares the
    // database Flyway migrated on a pooled connection that closes after 10 idle seconds.
    testImplementation("com.h2database:h2:2.5.252")
    testImplementation("org.springframework.boot:spring-boot-starter-test") {
        exclude(module = "spock-core")
        exclude(module = "junit-vintage-engine")
    }
    testImplementation("org.junit.platform:junit-platform-launcher")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-jdbc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jdbc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-resttestclient")
    testImplementation("org.spockframework:spock-core:2.5-groovy-6.0") {
        exclude(group = "org.apache.groovy")
    }
    testImplementation("org.spockframework:spock-spring:2.5-groovy-6.0") {
        exclude(group = "org.apache.groovy")
    }
    testImplementation("org.apache.groovy:groovy:6.0.1")
    testImplementation("org.apache.groovy:groovy-json:6.0.1")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")

    // TODO: migrate to WireMock
    testImplementation("org.mock-server:mockserver-netty:9.4.1")
    testImplementation("org.mock-server:mockserver-spring-test-listener:9.4.1")

    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.mockftpserver:MockFtpServer:3.2.0")
    testImplementation("io.github.codedabble-dev:java-snapshot-testing-spock:4.2.2")
    testImplementation("io.github.codedabble-dev:java-snapshot-testing-junit5:4.2.2")
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:$springModulithVersion")
    }
}

tasks {
    test {
        val databaseLeftovers = layout.buildDirectory.dir("metrics/db-leftovers")
        outputs.dir(databaseLeftovers)
        doFirst { databaseLeftovers.get().asFile.deleteRecursively() }

        val stateLeftovers = layout.buildDirectory.dir("metrics/state-leftovers")
        outputs.dir(stateLeftovers)
        doFirst { stateLeftovers.get().asFile.deleteRecursively() }

        // Enable parallel test execution for faster builds
        maxParallelForks =
            (System.getProperty("maxParallelForks")?.toIntOrNull())
                ?: if (System.getenv("CI") == "true") {
                    2
                } else {
                    3 // fewer forks = better Spring context cache reuse
                }
    }

    bootRun {
        systemProperty("file.encoding", "utf-8")
        systemProperty("spring.profiles.active", "dev")
    }

    jacocoTestReport {
        dependsOn(test)
        executionData.setFrom(fileTree(layout.buildDirectory.dir("jacoco")).include("test.exec", "*-shard-*.exec"))
        reports {
            xml.required.set(true)
            html.required.set(true)
            csv.required.set(false)
        }
    }

    check {
        dependsOn(jacocoTestReport)
        dependsOn(jacocoTestCoverageVerification)
    }

    named("pmdTest") {
        enabled = false
    }

    withType<Pmd> {
        exclude { element -> element.file.path.contains("generated-sources") }
    }

    val testShards = providers.gradleProperty("testShards").map(String::toInt).orNull
    val testShard = providers.gradleProperty("testShard").map(String::toInt).orNull
    val testJvmsPerShard = providers.gradleProperty("testJvmsPerShard").map(String::toInt).orNull
    if (testShards != null && testShard != null && testJvmsPerShard != null) {
        val testJvms = testShards * testJvmsPerShard
        val recordedTestSeconds =
            providers
                .gradleProperty("testTimings")
                .flatMap { providers.fileContents(layout.projectDirectory.file(it)).asText }
                .orElse("")
                .get()
        val testJvmOfTestClass = balanceTestClassesAcrossTestJvms(recordedTestSeconds, testJvms)
        val testJvmTasks =
            List(testJvmsPerShard) { jvmOfShard ->
                val testJvm = testShard * testJvmsPerShard + jvmOfShard
                register<Test>("testJvm$jvmOfShard") {
                    description = "Runs the test classes the shard plan gives test JVM $testJvm of $testJvms"
                    testClassesDirs =
                        sourceSets.test
                            .get()
                            .output.classesDirs
                    classpath = sourceSets.test.get().runtimeClasspath
                    maxParallelForks = 1
                    outputs.cacheIf { false }
                    useJUnitPlatform { excludeTags("architecture") }
                    exclude { element ->
                        if (element.isDirectory) {
                            false
                        } else {
                            val testClass = element.path.substringBefore('$').removeSuffix(".class")
                            (testJvmOfTestClass[testClass] ?: Math.floorMod(testClass.hashCode(), testJvms)) != testJvm
                        }
                    }
                }
            }
        register("testShard") {
            description = "Runs this shard's test JVMs side by side"
            dependsOn(testJvmTasks)
        }
    }

    register<Test>("architectureTest") {
        description = "Runs the tests that read the compiled classes' structure, which need no database"
        testClassesDirs =
            sourceSets.test
                .get()
                .output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        useJUnitPlatform { includeTags("architecture") }
        extensions.configure<JacocoTaskExtension> { isEnabled = false }
    }

    register<JavaExec>("springContextGroups") {
        description = "Groups the test classes Spring runs on one cached context, for the CI test shard plan"
        val report = layout.buildDirectory.file("metrics/spring-context-groups.tsv")
        val testClassesDirs =
            sourceSets.test
                .get()
                .output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        mainClass = "ee.tuleva.onboarding.testsupport.SpringContextGroups"
        inputs.files(testClassesDirs)
        outputs.file(report)
        argumentProviders.add(
            CommandLineArgumentProvider { testClassesDirs.map { it.path } + report.get().asFile.path },
        )
    }

    register<Exec>("scorecard") {
        dependsOn(test, jacocoTestReport, named("pmdMain"))
        commandLine("python3", "scripts/scorecard.py")
    }

    jacocoTestCoverageVerification {
        dependsOn(test)
        executionData.setFrom(fileTree(layout.buildDirectory.dir("jacoco")).include("test.exec", "*-shard-*.exec"))
        violationRules {
            rule {
                element = "PACKAGE"
                includes =
                    listOf("ee.tuleva.onboarding.aml", "ee.tuleva.onboarding.aml.*", "ee.tuleva.onboarding.aml.**")

                limit {
                    counter = "CLASS"
                    value = "COVEREDRATIO"
                    minimum = "1.0".toBigDecimal()
                }

                limit {
                    counter = "METHOD"
                    value = "COVEREDRATIO"
                    minimum = "0.9".toBigDecimal()
                }

                limit {
                    counter = "LINE"
                    value = "COVEREDRATIO"
                    minimum = "0.91".toBigDecimal()
                }

                limit {
                    counter = "BRANCH"
                    value = "COVEREDRATIO"
                    minimum = "0.74".toBigDecimal()
                }

                limit {
                    counter = "INSTRUCTION"
                    value = "COVEREDRATIO"
                    minimum = "0.91".toBigDecimal()
                }
            }
            rule {
                element = "PACKAGE"
                includes = listOf("ee.tuleva.onboarding.investment.check.tracking")

                limit {
                    counter = "CLASS"
                    value = "COVEREDRATIO"
                    minimum = "1.0".toBigDecimal()
                }

                limit {
                    counter = "METHOD"
                    value = "COVEREDRATIO"
                    minimum = "0.98".toBigDecimal()
                }

                limit {
                    counter = "LINE"
                    value = "COVEREDRATIO"
                    minimum = "0.99".toBigDecimal()
                }

                limit {
                    counter = "BRANCH"
                    value = "COVEREDRATIO"
                    minimum = "0.90".toBigDecimal()
                }

                limit {
                    counter = "INSTRUCTION"
                    value = "COVEREDRATIO"
                    minimum = "0.98".toBigDecimal()
                }
            }
            rule {
                element = "PACKAGE"
                includes =
                    listOf(
                        "ee.tuleva.onboarding.deadline",
                        "ee.tuleva.onboarding.deadline.*",
                        "ee.tuleva.onboarding.deadline.**",
                    )

                limit {
                    counter = "CLASS"
                    value = "COVEREDRATIO"
                    minimum = "1.0".toBigDecimal()
                }

                limit {
                    counter = "METHOD"
                    value = "COVEREDRATIO"
                    minimum = "0.98".toBigDecimal()
                }

                limit {
                    counter = "LINE"
                    value = "COVEREDRATIO"
                    minimum = "0.99".toBigDecimal()
                }

                limit {
                    counter = "BRANCH"
                    value = "COVEREDRATIO"
                    minimum = "1.0".toBigDecimal()
                }

                limit {
                    counter = "INSTRUCTION"
                    value = "COVEREDRATIO"
                    minimum = "0.99".toBigDecimal()
                }
            }
        }
    }

    register<ExecTask>("setupGitHooks") {
        group = "git hooks"
        description = "Configures git hooks for the project"

        doLast {
            val operatingSystem =
                org.gradle.internal.os.OperatingSystem
                    .current()
            val shellCommand = if (operatingSystem.isWindows) "cmd" else "sh"
            val shellArg = if (operatingSystem.isWindows) "/c" else "-c"

            execOps.exec {
                commandLine(shellCommand, shellArg, "git config core.hooksPath .githooks")
            }
            execOps.exec {
                commandLine(shellCommand, shellArg, "chmod +x .githooks/*")
            }
            println("Git hooks configured successfully!")
        }
    }

    register<ExecTask>("generateXSDClasses") {
        group = "code generation"
        description = "Generates Java classes from XSD files"

        val xjcClasspath = configurations["xjc"].asPath

        val iso20022Dir = file("$projectDir/src/main/resources/banking/iso20022")
        val iso20022OutputDir = file("${layout.buildDirectory.get()}/generated-sources/iso20022")
        val iso20022Schemas =
            listOf(
                file("$iso20022Dir/camt.060.001.03.xsd") to "ee.tuleva.onboarding.banking.iso20022.camt060",
                file("$iso20022Dir/camt.052.001.02.xsd") to "ee.tuleva.onboarding.banking.iso20022.camt052",
                file("$iso20022Dir/camt.053.001.02.xsd") to "ee.tuleva.onboarding.banking.iso20022.camt053",
            )

        val ariregisterDir = file("$projectDir/src/main/resources/ariregister")
        val ariregisterOutputDir = file("${layout.buildDirectory.get()}/generated-sources/ariregister")
        val ariregisterSchemas =
            listOf(
                file("$ariregisterDir/ettevottegaSeotudIsikud_v1.xsd") to "ee.tuleva.onboarding.ariregister.generated",
                file(
                    "$ariregisterDir/detailandmed_v2.xsd",
                ) to "ee.tuleva.onboarding.ariregister.generated.detailandmed",
                file(
                    "$ariregisterDir/tegelikudKasusaajad_v2.xsd",
                ) to "ee.tuleva.onboarding.ariregister.generated.kasusaajad",
            )

        val taxWinDir = file("$projectDir/src/main/resources/taxwin")
        val taxWinOutputDir = file("${layout.buildDirectory.get()}/generated-sources/taxwin")
        val taxCertificateSchema = file("$taxWinDir/taxcertificate_v2.xsd")

        val bindingsFile = file("$projectDir/src/main/resources/jaxb-bindings.xjb")

        inputs.files(configurations["xjc"]).withNormalizer(ClasspathNormalizer::class.java)
        inputs.dir(iso20022Dir).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.dir(ariregisterDir).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.dir(taxWinDir).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.file(bindingsFile).withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.dir(iso20022OutputDir)
        outputs.dir(ariregisterOutputDir)
        outputs.dir(taxWinOutputDir)
        outputs.cacheIf { true }

        doLast {
            iso20022OutputDir.deleteRecursively()
            iso20022OutputDir.mkdirs()
            iso20022Schemas.forEach { (schemaFile, packageName) ->
                execOps.exec {
                    executable = "java"
                    args(
                        "-cp",
                        xjcClasspath,
                        "com.sun.tools.xjc.XJCFacade",
                        "-no-header",
                        "-extension",
                        "-d",
                        iso20022OutputDir.absolutePath,
                        "-p",
                        packageName,
                        "-b",
                        bindingsFile.absolutePath,
                        schemaFile.absolutePath,
                    )
                }
            }

            ariregisterOutputDir.deleteRecursively()
            ariregisterOutputDir.mkdirs()
            ariregisterSchemas.forEach { (schemaFile, packageName) ->
                execOps.exec {
                    executable = "java"
                    args(
                        "-Xss4m",
                        "-cp",
                        xjcClasspath,
                        "com.sun.tools.xjc.XJCFacade",
                        "-no-header",
                        "-nv",
                        "-extension",
                        "-d",
                        ariregisterOutputDir.absolutePath,
                        "-p",
                        packageName,
                        "-b",
                        bindingsFile.absolutePath,
                        schemaFile.absolutePath,
                    )
                }
            }

            taxWinOutputDir.mkdirs()
            execOps.exec {
                executable = "java"
                args(
                    "-cp",
                    xjcClasspath,
                    "com.sun.tools.xjc.XJCFacade",
                    "-nv",
                    "-extension",
                    "-d",
                    taxWinOutputDir.absolutePath,
                    "-p",
                    "ee.tuleva.onboarding.taxwin.income.generated",
                    taxCertificateSchema.absolutePath,
                )
            }
        }
    }

    build {
        dependsOn("generateXSDClasses")
        dependsOn("setupGitHooks")
    }
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(tasks.named("generateXSDClasses"))
}

sourceSets {
    main {
        java {
            srcDir("${layout.buildDirectory.get()}/generated-sources/iso20022")
            srcDir("${layout.buildDirectory.get()}/generated-sources/ariregister")
            srcDir("${layout.buildDirectory.get()}/generated-sources/taxwin")
        }
    }
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
    options.compilerArgs.add("-Xlint:all")
    options.compilerArgs.add("-Xlint:-processing")
    options.compilerArgs.add("-Xlint:-path")
    options.compilerArgs.add("-Xlint:-serial")
    options.compilerArgs.add("-Xdiags:verbose")
    options.compilerArgs.add("-Xmaxwarns")
    options.compilerArgs.add("1000")
//    options.compilerArgs.add("-Werror")
    options.errorprone {
        enabled.set(providers.gradleProperty("skipErrorProne").map { it != "true" }.orElse(true))
        disableAllChecks = true
        error("NullAway")
        option("NullAway:OnlyNullMarked", "true")
        option("NullAway:JSpecifyMode", "true")
        excludedPaths = ".*/generated-sources/.*"
    }
}

tasks.withType<GroovyCompile> {
    // The joint Groovy/Java compile of the whole test tree runs in Gradle's compiler worker, which
    // outgrew the 2 GB default heap of an 8 GB machine. The worker stays resident through the
    // tests, so it gets what the compile needs and no more.
    groovyOptions.forkOptions.memoryMaximumSize = "3g"
}

tasks.withType<Test> {
    testLogging {
        events =
            setOf(
                FAILED,
                SKIPPED,
                STANDARD_OUT,
                STANDARD_ERROR,
            )
        showCauses = true
        showExceptions = true
        showStackTraces = true
        exceptionFormat = FULL
    }
    useJUnitPlatform()
    shouldRunAfter(tasks.spotlessCheck)
    extensions.configure<JacocoTaskExtension> {
        includes = listOf("ee.tuleva.*", "db.migration.*")
    }
    inputs.property("springProfiles", providers.environmentVariable("SPRING_PROFILES_ACTIVE").orElse(""))
    jvmArgs(
        "-XX:+UseParallelGC",
        "-XX:+UseCompactObjectHeaders",
        "-XX:+HeapDumpOnOutOfMemoryError",
        "-XX:HeapDumpPath=/tmp/heapdump.hprof",
    )
    systemProperty("user.timezone", "UTC")
    // Spring keeps 32 contexts per fork by default; 32 full application contexts no longer fit in 2 GB
    systemProperty("spring.test.context.cache.maxSize", "16")
    // GitHub-hosted ubuntu-latest (public repository): 16GB RAM, 2 test JVMs × 2GB = 4GB, leaves the
    // rest for OS/Gradle/PostgreSQL
    // Local dev: 16GB RAM, 3 forks × 2GB = 6GB, leaves 10GB for OS/IDE
    maxHeapSize = "2g"
    // A test JVM gets ~4x slower per Spring context after ~300 test classes as contexts accumulate; recycle it
    forkEvery = 250
}

fun balanceTestClassesAcrossTestJvms(
    recordedTestSeconds: String,
    testJvms: Int,
): Map<String, Int> {
    val groups =
        recordedTestSeconds
            .lineSequence()
            .filter { it.isNotBlank() }
            .map { line ->
                line.split('\t').let {
                    RecordedTestClass(
                        testClass = it[0],
                        seconds = it[1].toDouble(),
                        springContextGroup = it[2],
                        contextStartSeconds = it[3].toDouble(),
                    )
                }
            }.groupBy { it.springContextGroup }
            .values
    val secondsOfOneTestJvm = groups.sumOf { it.secondsInOneTestJvm() } / testJvms
    val testJvmSeconds = DoubleArray(testJvms)
    return groups
        .flatMap { group -> splitIntoShares(group, secondsOfOneTestJvm) }
        .sortedWith(
            compareByDescending<List<RecordedTestClass>> { it.secondsInOneTestJvm() }.thenBy { it.first().testClass },
        ).flatMap { classes ->
            val testJvm = testJvmSeconds.indices.minBy { testJvmSeconds[it] }
            testJvmSeconds[testJvm] += classes.secondsInOneTestJvm()
            classes.map { it.testClass to testJvm }
        }.toMap()
}

fun splitIntoShares(
    group: List<RecordedTestClass>,
    secondsOfOneTestJvm: Double,
): List<List<RecordedTestClass>> {
    val shares = Math.ceil(group.secondsInOneTestJvm() / secondsOfOneTestJvm).toInt().coerceAtLeast(1)
    val shareSeconds = DoubleArray(shares)
    val classesOfShare = List(shares) { mutableListOf<RecordedTestClass>() }
    val longestFirst = compareByDescending<RecordedTestClass> { it.seconds }.thenBy { it.testClass }
    group.sortedWith(longestFirst).forEach { testClass ->
        val share = shareSeconds.indices.minBy { shareSeconds[it] }
        shareSeconds[share] += testClass.seconds
        classesOfShare[share] += testClass
    }
    return classesOfShare.filter { it.isNotEmpty() }
}

fun List<RecordedTestClass>.secondsInOneTestJvm() = sumOf { it.seconds } + first().contextStartSeconds

data class RecordedTestClass(
    val testClass: String,
    val seconds: Double,
    val springContextGroup: String,
    val contextStartSeconds: Double,
)
