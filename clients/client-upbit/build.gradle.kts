// Upbit Open API protocol only (06-증권사-연결.md 6-14): public QUOTATION GETs, no key. Used by broker-upbit-server alone.
// Public quotes only by the user's rule: no order, withdrawal, deposit or any non-GET request exists here.
plugins {
    id("pass.spring-library")
}

dependencies {
    api(project(":libs:core-enum"))
    implementation(project(":libs:support-logging"))
    api("org.springframework:spring-web")
    api("tools.jackson.core:jackson-databind")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
