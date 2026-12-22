/*
 * Facile JDBC Library (@__identifier__@).
 * Copyright (c) @__year__@ Franz Wilhelmstötter
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Author:
 *    Franz Wilhelmstötter (franz.wilhelmstoetter@gmail.com)
 */

/**
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @since 1.2
 * @version 1.2
 */

plugins {
	java
	`java-library`
	`maven-publish`
	alias(libs.plugins.jmh)
}

description = "FacileJDBC Library"

extra["moduleName"] = "io.jenetics.facilejdbc"

dependencies {
	testImplementation(libs.assertj.core)
	testImplementation(libs.hsqldb)
	testImplementation(libs.javafaker)
	testImplementation(libs.jpx)
	testImplementation(libs.testng)
	testRuntimeOnly(libs.postgresql)

	jmh(libs.hsqldb)
}

jmh {
	includeTests.set(false)
}

val gpxIntegrationEnabled = providers.environmentVariable("GPX_TEST_JDBC_URL")
	.map { it.isNotBlank() }
	.orElse(false)

tasks.named<Test>("test") {
	inputs.property("gpxIntegrationEnabled", gpxIntegrationEnabled)
	outputs.doNotCacheIf("GPX integration tests use an external PostgreSQL database") {
		gpxIntegrationEnabled.get()
	}
	outputs.upToDateWhen { !gpxIntegrationEnabled.get() }
}
