plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("bulkhead", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")
	testModules("test")
}
