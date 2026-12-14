plugins { id("org.jbax.publishing-conventions") }

dependencies {
	bomPlatform(libs.micronaut.platform)

	annotationProcessor(libs.micronaut.inject.java)

	apiModules("annotations")

	implementation(libs.micronaut.core.processor)
}
