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
package io.jenetics.facilejdbc.spi;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class SqlTypeMapperHolderTest {

	private record Request(String kind, List<String> calls) {}
	private record Mapped(String value) {}
	private static final IllegalArgumentException FAILURE = new IllegalArgumentException("Conversion failed");

	public static final class FirstMapper extends SqlTypeMapper {
		@Override public Object convert(final Object value) {
			if (value instanceof Request request) {
				request.calls().add("first");
				return switch (request.kind()) {
					case "first" -> new Mapped("first");
					case "null" -> null;
					case "copy" -> new Request(request.kind(), request.calls());
					case "failure" -> throw FAILURE;
					default -> value;
				};
			}
			return value;
		}
	}

	public static final class SecondMapper extends SqlTypeMapper {
		@Override public Object convert(final Object value) {
			if (value instanceof Request request) {
				request.calls().add("second");
				if (request.kind().equals("second")) {
					return new Mapped("second");
				}
			}
			return value;
		}
	}

	public static final class NullMapper extends SqlTypeMapper {
		@Override public Object convert(final Object value) {
			return value == null ? "SQL NULL" : value;
		}
	}

	@Test
	public void noProvidersPreserveIdentityAndUnwrapOptionalValues() throws Exception {
		final var mapper = holder();
		final var value = new Object();
		Assert.assertSame(mapper.map(value), value);
		Assert.assertSame(mapper.map(Optional.of(value)), value);
		Assert.assertNull(mapper.map(Optional.empty()));
		Assert.assertNull(mapper.map(null));
	}

	@Test
	public void singleProviderConvertsUnwrappedValuesAndPreservesUnknownValues() throws Exception {
		final var mapper = holder(FirstMapper.class);
		final var calls = new ArrayList<String>();
		Assert.assertEquals(mapper.map(Optional.of(new Request("first", calls))), new Mapped("first"));
		Assert.assertEquals(calls, List.of("first"));
		final var unknown = new Object();
		Assert.assertSame(mapper.map(unknown), unknown);
	}

	@Test
	public void nullAndEmptyOptionalArePassedToProvider() throws Exception {
		final var mapper = holder(NullMapper.class);
		Assert.assertEquals(mapper.map(null), "SQL NULL");
		Assert.assertEquals(mapper.map(Optional.empty()), "SQL NULL");
	}

	@Test(dataProvider = "conversionCases")
	public void multipleProvidersStopAtFirstConversion(
		final String kind,
		final List<String> expectedCalls
	) throws Exception {
		final var mapper = holder(FirstMapper.class, SecondMapper.class);
		final var calls = new ArrayList<String>();
		final var request = new Request(kind, calls);
		final var converted = mapper.map(request);
		switch (kind) {
			case "first", "second" -> Assert.assertEquals(converted, new Mapped(kind));
			case "unknown" -> Assert.assertSame(converted, request);
			case "null" -> Assert.assertNull(converted);
			case "copy" -> {
				Assert.assertNotSame(converted, request);
				Assert.assertEquals(converted, request);
			}
			default -> throw new AssertionError("Unexpected case: " + kind);
		}
		Assert.assertEquals(calls, expectedCalls);
	}

	@DataProvider
	public Object[][] conversionCases() {
		return new Object[][] {
			{"first", List.of("first")},
			{"second", List.of("first", "second")},
			{"unknown", List.of("first", "second")},
			{"null", List.of("first")},
			{"copy", List.of("first")}
		};
	}

	@Test
	public void conversionFailureIsNotHiddenByLaterProvider() throws Exception {
		final var mapper = holder(FirstMapper.class, SecondMapper.class);
		final var calls = new ArrayList<String>();
		final var thrown = Assert.expectThrows(IllegalArgumentException.class,
			() -> mapper.map(new Request("failure", calls)));
		Assert.assertSame(thrown, FAILURE);
		Assert.assertEquals(calls, List.of("first"));
	}

	@Test
	public void isolatedProvidersDoNotReplaceDefaultMapperOrContextLoader() throws Exception {
		final var loader = Thread.currentThread().getContextClassLoader();
		final var instant = Instant.parse("2024-06-07T12:34:56Z");
		final var expected = instant.atOffset(ZoneOffset.UTC);
		Assert.assertEquals(SqlTypeMapper.map(instant), expected);
		holder();
		holder(FirstMapper.class, SecondMapper.class);
		Assert.assertSame(Thread.currentThread().getContextClassLoader(), loader);
		Assert.assertEquals(SqlTypeMapper.map(instant), expected);
	}

	@SafeVarargs
	private static SqlTypeMapperHolder holder(
		final Class<? extends SqlTypeMapper>... providers
	) throws Exception {
		// Initialize the normal singleton before changing this thread's service configuration.
		Class.forName(SqlTypeMapperHolder.class.getName(), true,
			SqlTypeMapperHolder.class.getClassLoader());
		final var thread = Thread.currentThread();
		final var originalLoader = thread.getContextClassLoader();
		final var descriptor = Files.createTempFile("facilejdbc-mappers-", ".services");
		try {
			final List<String> names = new ArrayList<>();
			for (var provider : providers) names.add(provider.getName());
			Files.write(descriptor, names);
			final var url = descriptor.toUri().toURL();
			final var loader = new ClassLoader(originalLoader) {
				@Override public Enumeration<URL> getResources(final String name) throws IOException {
					return name.equals("META-INF/services/" + SqlTypeMapper.class.getName())
						? Collections.enumeration(List.of(url))
						: super.getResources(name);
				}
			};
			final var constructor = SqlTypeMapperHolder.class.getDeclaredConstructor();
			constructor.setAccessible(true);
			thread.setContextClassLoader(loader);
			return constructor.newInstance();
		} finally {
			thread.setContextClassLoader(originalLoader);
			Files.deleteIfExists(descriptor);
		}
	}

}
