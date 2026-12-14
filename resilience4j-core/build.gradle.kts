plugins { id("org.jbax.publishing-conventions") }

testMaxHeap("2g")

dependencies {
	testImplementation(libs.mock.clock)
}
