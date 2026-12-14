plugins { id("org.jbax.publishing-conventions") }

exclusiveTestResource("wiremock-8090")

dependencies {
	annotationProcessor(libs.spring.boot3.autoconfigure.processor)
	annotationProcessor(libs.spring.boot3.config.processor)

	apiModules("spring6")
	implementationModules("micrometer")

	optionalModules("reactor")
	optionalImplementation(libs.spring.boot3.actuator, libs.spring.boot3.aop, libs.spring.boot3.webflux)

	testModules("rxjava2", "rxjava3", "test")
	testFixturesModules("micrometer")
	testImplementation(libs.vavr)
	testImplementation(libs.feign.wiremock)
	testImplementation(libs.metrics.core)
	testImplementation(libs.micrometer.registry.prometheus)
	testImplementation(libs.spring.boot3.test)
	testImplementation(libs.spring.boot3.web)
	testImplementation(libs.spring.cloud3.context)
	testImplementation(libs.spring.cloud3.openfeign.core)
	testImplementation(libs.spring.cloud3.starter.openfeign)
}
