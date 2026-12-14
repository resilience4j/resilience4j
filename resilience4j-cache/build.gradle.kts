plugins { id("org.jbax.publishing-conventions") }

dependencies {
	apiModules("core")
	api(libs.jcache)

	testModules("rxjava2")
	testFixturesModules("core")
}
