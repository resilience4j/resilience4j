plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("core")

	testFixturesModules("core")
	testImplementation(libs.vavr)
}
