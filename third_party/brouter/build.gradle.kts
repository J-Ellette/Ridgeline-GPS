// BRouter's routing engine (https://github.com/abrensch/brouter), MIT licence (see LICENSE), vendored
// unchanged: the brouter-core, -mapaccess, -codec, -expressions and -util modules at v1.7.10
// (commit 4d2639af77ea5ed9c30d3e400764eb6f9e8522da), plus the stock hiking-mountain profile and
// lookups.dat as resources. See README.md for how to update it.
plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Third-party code: don't fail the build on its warnings.
    options.compilerArgs.add("-nowarn")
}
