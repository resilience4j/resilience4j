plugins {
	id("org.jbax.publishing-conventions")
	alias(libs.plugins.kotlin.jvm)
}

dependencies {
	implementation(libs.kotlin.stdlib)
	implementation(libs.kotlinx.coroutines.core)

	optionalModules("bulkhead", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")

	testFixturesModules("micrometer")
	testImplementation(libs.lincheck)
}
