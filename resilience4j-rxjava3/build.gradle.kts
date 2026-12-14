plugins { id("org.jbax.publishing-conventions") }

dependencies {
	api(libs.rxjava3)

	implementationModules("bulkhead", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")

	testModules("test")
	testFixturesModules("micrometer")
}
