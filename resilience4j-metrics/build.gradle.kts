plugins { id("org.jbax.publishing-conventions") }

dependencies {
	optionalModules("bulkhead", "circuitbreaker", "ratelimiter", "retry", "timelimiter")
	optionalImplementation(libs.metrics.core)

	testModules("test")
}
