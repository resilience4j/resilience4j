plugins { id("org.jbax.publishing-conventions") }

dependencies {
	bomPlatform(libs.micronaut.platform)

	annotationProcessor(libs.micronaut.inject.java)

	apiModules("annotations")

	implementationModules("framework-common")
	implementation(libs.micronaut.discovery.core)
	implementation(libs.micronaut.retry)
	implementation(libs.micronaut.router)
	implementation(libs.micronaut.validation)

	optionalModules("bulkhead", "circuitbreaker", "consumer", "ratelimiter", "retry", "rxjava2", "timelimiter")
	optionalImplementation(libs.micronaut.aop)

	compileOnlyModules("core", "reactor", "rxjava3")
	compileOnly(libs.micronaut.http)
	compileOnly(libs.micronaut.http.server)
	compileOnly(libs.reactor.core)
	compileOnly(libs.rxjava2)
	compileOnly(libs.rxjava3)

	testAnnotationProcessor(project(":resilience4j-micronaut-annotation"))
	testCompileOnly(project(":resilience4j-micronaut-annotation"))

	testImplementation(libs.cglib.nodep)
	testImplementation(libs.micronaut.http.client)
	testImplementation(libs.micronaut.http.server.netty)
	testImplementation(libs.micronaut.inject.groovy)
	testImplementation(libs.micronaut.jackson.databind)
	testImplementation(libs.micronaut.reactor)
	testImplementation(libs.micronaut.rxjava2)
	testImplementation(libs.micronaut.rxjava3)
	testImplementation(libs.micronaut.test.spock)
	testImplementation(libs.objenesis)
}
