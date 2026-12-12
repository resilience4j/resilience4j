plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("annotations", "consumer", "framework-common")

	optionalModules("metrics", "reactor", "rxjava2", "rxjava3")
	optionalImplementation(libs.aspectj.rt, libs.reactor.core, libs.rxjava2, libs.rxjava3, libs.spring6.context)

	compileOnly(libs.spring6.core)

	testFixturesModules("micrometer")
	testImplementation(libs.spring.boot3.aop)
	testImplementation(libs.spring.boot3.test)
	testImplementation(libs.spring.boot3.web)
}
