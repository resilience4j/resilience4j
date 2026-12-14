plugins { id("org.jbax.publishing-conventions") }

dependencies {
	api(libs.vavr)

	implementationModules("bulkhead", "cache", "circuitbreaker", "metrics", "ratelimiter", "retry")

	testModules("test")
	testImplementation(libs.metrics.core)
}
