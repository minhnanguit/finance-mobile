rootProject.name = "finance-mobile"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

include(":composeApp")
include(":core:common")
include(":core:presentation")
include(":core:network")
include(":core:auth")
include(":core:database")
include(":core:datastore")
include(":core:notification")
include(":core:reminder")
include(":core:sync")
include(":core:ledger")
include(":core:ledger-testing")
include(":core:budget")
include(":core:budget-testing")
include(":core:recurring")
include(":core:recurring-testing")
include(":core:capture")
include(":core:voice")
include(":core:speech")
include(":core:session")
include(":core:designsystem")
include(":core:ui")
include(":core:testing")
include(":feature:auth")
include(":feature:home")
include(":feature:accounts")
include(":feature:transactions")
include(":feature:budgets")
include(":feature:recurring")
include(":feature:capture")
include(":feature:reports")
include(":feature:settings")
include(":architecture-test")
