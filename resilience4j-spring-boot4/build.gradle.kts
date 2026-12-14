plugins { id("org.jbax.publishing-conventions") }

automaticModuleName("io.github.resilience4j.springboot")
exclusiveTestResource("wiremock-8090")

dependencies {
	annotationProcessor(libs.spring.boot4.autoconfigure.processor)
	annotationProcessor(libs.spring.boot4.config.processor)

	apiModules("spring6")

	implementationModules("micrometer")
	implementation(libs.spring.boot4.autoconfigure)
	implementation(libs.spring7.context)
	implementation(libs.spring7.core)

	optionalModules("reactor")
	optionalImplementation(
		libs.spring.boot4.actuator,
		libs.spring.boot4.aspectj,
		libs.spring.boot4.health,
		libs.spring.boot4.jackson,
		libs.spring.boot4.webflux,
		libs.spring.cloud5.context,
		libs.spring.cloud5.openfeign.core,
		libs.spring.cloud5.starter.openfeign
	)

	testModules("rxjava2", "rxjava3", "test")
	testFixturesModules("micrometer")
	testImplementation(libs.vavr)
	testImplementation(libs.feign.wiremock)
	testImplementation(libs.metrics.core)
	testImplementation(libs.micrometer.registry.prometheus)
	testImplementation(libs.spring.boot4.micrometer.metrics)
	testImplementation(libs.spring.boot4.test)
	testImplementation(libs.spring.boot4.webflux.test)
	testImplementation(libs.spring.boot4.webmvc.test)
}
