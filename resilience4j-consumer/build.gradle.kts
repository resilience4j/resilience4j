plugins { id("org.jbax.publishing-conventions") }

dependencies {
	implementationModules("circularbuffer", "core")
	testModules("circuitbreaker")
}
