plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("core")

	testModules("test")
	testFixturesModules("core")
	testImplementation(libs.mock.clock)
	testImplementation(libs.vavr)
}
