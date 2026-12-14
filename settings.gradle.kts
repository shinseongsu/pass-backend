pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "pass"

include(
    ":libs:core-enum",
    ":libs:contracts",
    ":libs:support-logging",
    ":libs:support-internal-api",
    ":libs:support-persistence",
    ":libs:support-auth-token",
    ":libs:support-kafka",
    ":libs:support-concurrency",
    ":clients:client-kis",
    ":clients:client-toss",
    ":clients:client-upbit",
    ":clients:client-bithumb",
    ":apps:gateway",
    ":apps:auth-server",
    ":apps:instrument-server",
    ":apps:market-server",
    ":apps:account-server",
    ":apps:broker-kis-server",
    ":apps:broker-fake-server",
    ":apps:broker-toss-server",
    ":apps:broker-upbit-server",
    ":apps:broker-bithumb-server",
    ":apps:broker-virtual-server",
    ":apps:risk-server",
    ":apps:trade-server",
    ":apps:notification-server",
    ":apps:admin-server",
    ":apps:strategy-server",
    ":apps:corporate-action-server",
    ":apps:insight-server",
    ":data:flink-jobs",
)
