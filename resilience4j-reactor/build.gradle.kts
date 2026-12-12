plugins { id("org.jbax.publishing-conventions") }

dependencies {
	api(libs.reactor.core)

	implementationModules("bulkhead", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")

	testModules("test")
	testFixturesModules("micrometer")
	testImplementation(libs.blockhound)
	testImplementation(libs.reactive.streams.tck)
	testImplementation(libs.reactor.test)
}
