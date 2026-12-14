plugins { id("org.jbax.publishing-conventions") }

dependencies {
	api(libs.rxjava2)

	implementationModules("bulkhead", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")

	testModules("test")
	testFixturesModules("micrometer")
}
