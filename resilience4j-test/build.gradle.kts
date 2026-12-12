plugins { id("org.jbax.internal-conventions") }

dependencies {
	api(libs.rxjava2)

	implementationModules("core")
	implementation(libs.vavr)
}
