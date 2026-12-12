pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "koshari"
include(":core-money")
include(":core-ledger")
include(":core-plans")
include(":domain")
include(":data")
include(":core-importer")
include(":core-export")
include(":app")
include(":macrobenchmark")
