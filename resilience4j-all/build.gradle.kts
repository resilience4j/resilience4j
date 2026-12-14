plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("bulkhead", "cache", "circuitbreaker", "micrometer", "ratelimiter", "retry", "timelimiter")
	testModules("test")
}
