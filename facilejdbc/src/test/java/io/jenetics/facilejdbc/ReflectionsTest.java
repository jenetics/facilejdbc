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
package io.jenetics.facilejdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.sql.SQLNonTransientException;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.testdb.ReflectionFixtures;

public class ReflectionsTest {

	private static final IllegalArgumentException CONSTRUCTOR_FAILURE =
		new IllegalArgumentException("Invalid record value");
	private static final AssertionError CONSTRUCTOR_ERROR = new AssertionError(
		"Constructor error"
	);
	private static final IllegalStateException ACCESSOR_FAILURE =
		new IllegalStateException("Accessor failed");
	private static final AssertionError ACCESSOR_ERROR = new AssertionError(
		"Accessor error"
	);
	private static final IOException CHECKED_FAILURE = new IOException(
		"Construction failed"
	);

	public record Guarded(int value, String name) {
		public Guarded {
			if (value == -1) throw CONSTRUCTOR_FAILURE;
			if (value == -2) throw CONSTRUCTOR_ERROR;
		}
		public Guarded(String name) { this(0, name); }
		@Override public int value() {
			if (value == -3) throw ACCESSOR_FAILURE;
			if (value == -4) throw ACCESSOR_ERROR;
			return value;
		}
	}

	private record Hidden(String value) {}

	public static final class CheckedConstruction {
		public CheckedConstruction() throws IOException {
			throw CHECKED_FAILURE;
		}
	}

	@Test
	public void selectsCanonicalConstructorAndPreservesComponentOrder()
		throws Exception
	{
		final var constructor = Reflections.ctor(Guarded.class);
		assertThat(constructor.getParameterTypes())
			.isEqualTo(new Class<?>[]{int.class, String.class});
		final var record = Reflections.create(
			constructor, new Object[]{7, "seven"}
		);
		assertThat(record).isEqualTo(new Guarded(7, "seven"));
		final var components = Guarded.class.getRecordComponents();
		assertThat(Reflections.value(components[0], record)).isEqualTo(7);
		assertThat(Reflections.value(components[1], record)).isEqualTo("seven");
	}

	@Test(dataProvider = "constructorFailures")
	public void constructorFailuresAreUnwrapped(
		final int value,
		final Throwable failure
	) {
		final var constructor = Reflections.ctor(Guarded.class);
		final var thrown = catchThrowableOfType(
			failure.getClass(),
			() -> Reflections.create(constructor, new Object[]{value, "value"})
		);
		assertThat(thrown).isSameAs(failure);
	}

	@DataProvider
	public Object[][] constructorFailures() {
		return new Object[][] {
			{-1, CONSTRUCTOR_FAILURE}, {-2, CONSTRUCTOR_ERROR}
		};
	}

	@Test(dataProvider = "accessorFailures")
	public void accessorFailuresAreUnwrapped(
		final int value,
		final Throwable failure
	) {
		final var component = Guarded.class.getRecordComponents()[0];
		final var record = new Guarded(value, "value");
		final var thrown = catchThrowableOfType(failure.getClass(),
			() -> Reflections.value(component, record));
		assertThat(thrown).isSameAs(failure);
	}

	@DataProvider
	public Object[][] accessorFailures() {
		return new Object[][] {{-3, ACCESSOR_FAILURE}, {-4, ACCESSOR_ERROR}};
	}

	@Test
	public void checkedConstructorFailureIsRetainedAsCause() throws Exception {
		final var constructor = CheckedConstruction.class.getConstructor();
		final var thrown = catchThrowableOfType(RuntimeException.class,
			() -> Reflections.create(constructor, new Object[0]));
		assertThat(thrown.getCause()).isSameAs(CHECKED_FAILURE);
	}


	@Test
	public void inaccessibleAccessorIsReportedAsSqlFailure() {
		final var record = ReflectionFixtures.hiddenRecord();
		final var component = record.getClass().getRecordComponents()[0];
		final var thrown = catchThrowableOfType(SQLNonTransientException.class,
			() -> Reflections.value(component, record));
		assertThat(thrown.getCause())
			.isInstanceOf(IllegalAccessException.class);
	}

	@Test
	public void inaccessibleConstructorIsReportedWithoutBypassingAccessChecks(

	) {
		final var constructor = Reflections.ctor(Hidden.class);
		assertThat(Modifier.isPrivate(constructor.getModifiers())).isTrue();
		final var thrown = catchThrowableOfType(IllegalArgumentException.class,
			() -> Reflections.create(constructor, new Object[]{"hidden"}));
		assertThat(thrown.getCause())
			.isInstanceOf(IllegalAccessException.class);
	}

}
