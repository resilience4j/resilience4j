plugins { id("org.jbax.publishing-conventions") }

dependencies {
	api(libs.micrometer.core)
	api(libs.micrometer.observation)

	implementationModules("bulkhead", "circuitbreaker", "ratelimiter", "retry", "timelimiter")

	testModules("test")
	testImplementation(libs.vavr)
	testImplementation(libs.micrometer.observation.test)
	testImplementation(libs.micrometer.registry.prometheus)
}
