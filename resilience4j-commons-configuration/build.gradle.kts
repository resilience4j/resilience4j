plugins { id("org.jbax.publishing-conventions") }

automaticModuleName("io.github.resilience4j.commons.configuration")

dependencies {
	apiModules("framework-common")
	api(libs.apache.commons.configuration2)

	runtimeOnly(libs.apache.commons.beanutils)
	runtimeOnly(libs.jackson.dataformat.yaml)
}
