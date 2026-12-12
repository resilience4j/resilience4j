plugins { id("org.jbax.publishing-conventions") }

dependencies {
	implementationModules("bulkhead", "circuitbreaker", "ratelimiter", "retry")
	optionalImplementation(libs.feign.core)
	testImplementation(libs.feign.wiremock)
}
