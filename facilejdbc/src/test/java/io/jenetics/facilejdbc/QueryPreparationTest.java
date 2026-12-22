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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static java.util.Collections.frequency;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class QueryPreparationTest {

	private enum Preparation { QUERY, INSERT, PREPARED_QUERY }

	@Test
	public void batchPreparationAndCloseCanThrowTheSameException() {
		final var failure = new SQLException("Driver failure");
		final var calls = new ArrayList<String>();
		final var statement = proxy(PreparedStatement.class, (_, method, _) -> {
			calls.add(method.getName());
			throw failure;
		});
		final var connection = proxy(Connection.class, (_, method, _) -> {
			assertThat(method.getName()).isEqualTo("prepareStatement");
			return statement;
		});
		final var query = Query.of("INSERT INTO sample VALUES(:id)")
			.withFetchSize(10);
		final var thrown = catchThrowableOfType(SQLException.class,
			() -> query.executeBatch(Batch.of(List.of()), connection));

		assertThat((Throwable)thrown).isSameAs(failure);
		assertThat(thrown.getSuppressed()).isEmpty();
		assertThat(calls).isEqualTo(List.of("setFetchSize", "close"));
	}

	@Test
	public void invalidChunkSizeIsRejectedBeforePreparingOrReadingRows() {
		final var connection = proxy(Connection.class, (_, method, _) -> {
			throw new AssertionError("Unexpected JDBC call: " + method);
		});
		final Batch batch = () -> {
			throw new AssertionError("Unexpected iteration");
		};
		final var query = Query.of("INSERT INTO sample VALUES(:id)");
		for (int size : new int[]{0, -1}) {
			assertThatExceptionOfType(IllegalArgumentException.class)
				.isThrownBy(() -> query.executeBatch(batch, size, connection));
		}
	}

	@Test(dataProvider = "preparationFailures")
	public void closesStatementOnPreparationFailure(
		final Preparation preparation,
		final String failingMethod,
		final boolean unchecked,
		final boolean closeFails
	) {
		final Exception failure = unchecked
			? new IllegalStateException("Preparation failed")
			: new SQLException("Preparation failed");
		final var closeFailure = new SQLException("Close failed");
		final List<String> calls = new ArrayList<>();
		final var statement = proxy(PreparedStatement.class, (_, method, _) -> {
			calls.add(method.getName());
			if (method.getName().equals("close")) {
				if (closeFails) {
					throw closeFailure;
				}
			} else if (method.getName().equals(failingMethod)) {
				throw failure;
			} else if (!List.of("setObject", "setFetchSize", "setQueryTimeout")
				.contains(method.getName()))
			{
				throw new AssertionError(
					"Unexpected statement call: " + method
				);
			}
			return null;
		});
		final var connection = proxy(Connection.class, (_, method, args) -> {
			assertThat(method.getName()).isEqualTo("prepareStatement");
			assertThat(args).hasSize(preparation == Preparation.INSERT ? 2 : 1);
			if (preparation == Preparation.INSERT) {
				assertThat(args[1]).isEqualTo(Statement.RETURN_GENERATED_KEYS);
			}
			return statement;
		});
		final var query = Query.of("INSERT INTO sample VALUES(:value)")
			.on(Param.value("value", 1))
			.withFetchSize(10)
			.withTimeout(Duration.ofSeconds(5));

		final var thrown = catchThrowableOfType(Exception.class, () -> {
			switch (preparation) {
				case QUERY -> query.execute(connection);
				case INSERT -> query.executeInsert(connection);
				case PREPARED_QUERY -> query.prepareQuery(connection);
			}
		});

		assertThat(thrown).isSameAs(failure);
		assertThat(frequency(calls, "close")).isEqualTo(1);
		assertThat(thrown.getSuppressed()).isEqualTo(
			closeFails ? new Throwable[]{closeFailure} : new Throwable[0]
		);
	}

	@DataProvider
	public Object[][] preparationFailures() {
		return new Object[][] {
			{Preparation.QUERY, "setObject", false, false},
			{Preparation.INSERT, "setObject", false, false},
			{Preparation.QUERY, "setObject", true, false},
			{Preparation.INSERT, "setObject", true, false},
			{Preparation.QUERY, "setObject", false, true},
			{Preparation.INSERT, "setObject", false, true},
			{Preparation.QUERY, "setFetchSize", false, false},
			{Preparation.INSERT, "setFetchSize", false, false},
			{Preparation.QUERY, "setQueryTimeout", false, false},
			{Preparation.INSERT, "setQueryTimeout", false, false},
			{Preparation.PREPARED_QUERY, "setFetchSize", false, false},
			{Preparation.PREPARED_QUERY, "setQueryTimeout", false, false},
			{Preparation.PREPARED_QUERY, "setQueryTimeout", false, true}
		};
	}

	@Test
	public void successfulPreparationTransfersStatementOwnership()
		throws SQLException
	{
		final List<String> calls = new ArrayList<>();
		final var statement = proxy(PreparedStatement.class, (_, method, _) -> {
			calls.add(method.getName());
			return null;
		});
		final var connection = proxy(Connection.class, (_, method, _) -> {
			assertThat(method.getName()).isEqualTo("prepareStatement");
			return statement;
		});

		try (var prepared = Query.of("INSERT INTO sample VALUES(:value)")
			.on(Param.value("value", 1))
			.withFetchSize(10)
			.withTimeout(Duration.ofSeconds(5))
			.prepareQuery(connection))
		{
			assertThat(prepared).isNotNull();
			assertThat(calls)
				.isEqualTo(List.of("setFetchSize", "setQueryTimeout"));
		}

		assertThat(calls)
			.isEqualTo(List.of("setFetchSize", "setQueryTimeout", "close"));
	}

	@Test(dataProvider = "validTimeouts")
	public void convertsTimeoutToJdbcSeconds(
		final Duration timeout,
		final Integer expected
	) throws SQLException {
		final List<Integer> timeouts = new ArrayList<>();
		final var statement = proxy(
			PreparedStatement.class,
			(_, method, args) -> {
				if (method.getName().equals("setQueryTimeout")) {
					timeouts.add((Integer)args[0]);
				} else {
					assertThat(method.getName()).isEqualTo("close");
				}
				return null;
			}
		);
		final var connection = proxy(Connection.class, (_, method, _) -> {
			assertThat(method.getName()).isEqualTo("prepareStatement");
			return statement;
		});
		final var query = Query.of("VALUES(1)").withTimeout(timeout);

		try (var prepared = query.prepareQuery(connection)) {
			assertThat(prepared).isNotNull();
			assertThat(timeouts)
				.isEqualTo(expected == null ? List.of() : List.of(expected));
		}
		assertThat(query.timeout()).isEqualTo(Optional.ofNullable(timeout));
	}

	@DataProvider
	public Object[][] validTimeouts() {
		return new Object[][] {
			{null, null},
			{Duration.ZERO, 0},
			{Duration.ofNanos(1), 1},
			{Duration.ofMillis(500), 1},
			{Duration.ofSeconds(1), 1},
			{Duration.ofSeconds(1, 1), 2},
			{
				Duration.ofSeconds(Integer.MAX_VALUE - 1L, 999_999_999),
				Integer.MAX_VALUE
			},
			{Duration.ofSeconds(Integer.MAX_VALUE), Integer.MAX_VALUE}
		};
	}

	@Test(dataProvider = "invalidTimeouts")
	public void rejectsInvalidTimeoutBeforePreparation(final Duration timeout) {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> Query.of("VALUES(1)").withTimeout(timeout));
	}

	@DataProvider
	public Object[][] invalidTimeouts() {
		return new Object[][] {
			{Duration.ofNanos(-1)},
			{Duration.ofSeconds(-1)},
			{Duration.ofSeconds(Integer.MAX_VALUE, 1)},
			{Duration.ofSeconds(Integer.MAX_VALUE + 1L)},
			{Duration.ofSeconds(1L << 32)},
			{Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)}
		};
	}

	private static <T> T proxy(
		final Class<T> type,
		final InvocationHandler handler
	) {
		return type.cast(Proxy.newProxyInstance(
			type.getClassLoader(),
			new Class<?>[]{type},
			handler
		));
	}

}
