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

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class QueryPreparationTest {

	@Test(dataProvider = "preparationFailures")
	public void closesStatementOnPreparationFailure(
		final boolean insert,
		final String failingMethod,
		final boolean unchecked,
		final boolean closeFails
	) {
		final Exception failure = unchecked
			? new IllegalStateException("Preparation failed")
			: new SQLException("Preparation failed");
		final var closeFailure = new SQLException("Close failed");
		final List<String> calls = new ArrayList<>();
		final var statement = proxy(PreparedStatement.class, (p, method, args) -> {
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
				throw new AssertionError("Unexpected statement call: " + method);
			}
			return null;
		});
		final var connection = proxy(Connection.class, (p, method, args) -> {
			Assert.assertEquals(method.getName(), "prepareStatement");
			Assert.assertEquals(args.length, insert ? 2 : 1);
			if (insert) {
				Assert.assertEquals(args[1], Statement.RETURN_GENERATED_KEYS);
			}
			return statement;
		});
		final var query = Query.of("INSERT INTO sample VALUES(:value)")
			.on(Param.value("value", 1))
			.withFetchSize(10)
			.withTimeout(Duration.ofSeconds(5));

		final var thrown = Assert.expectThrows(Exception.class, () -> {
			if (insert) {
				query.executeInsert(connection);
			} else {
				query.prepareQuery(connection);
			}
		});

		Assert.assertSame(thrown, failure);
		Assert.assertEquals(frequency(calls, "close"), 1);
		Assert.assertEquals(
			thrown.getSuppressed(),
			closeFails ? new Throwable[]{closeFailure} : new Throwable[0]
		);
	}

	@DataProvider
	public Object[][] preparationFailures() {
		return new Object[][] {
			{false, "setObject", false, false},
			{true, "setObject", false, false},
			{false, "setObject", true, false},
			{true, "setObject", true, false},
			{false, "setObject", false, true},
			{true, "setObject", false, true},
			{false, "setFetchSize", false, false},
			{true, "setFetchSize", false, false},
			{false, "setQueryTimeout", false, false},
			{true, "setQueryTimeout", false, false}
		};
	}

	@Test
	public void successfulPreparationTransfersStatementOwnership()
		throws SQLException
	{
		final List<String> calls = new ArrayList<>();
		final var statement = proxy(PreparedStatement.class, (p, method, args) -> {
			calls.add(method.getName());
			return null;
		});
		final var connection = proxy(Connection.class, (p, method, args) -> {
			Assert.assertEquals(method.getName(), "prepareStatement");
			return statement;
		});

		try (var prepared = Query.of("INSERT INTO sample VALUES(:value)")
			.on(Param.value("value", 1))
			.prepareQuery(connection))
		{
			Assert.assertNotNull(prepared);
			Assert.assertEquals(calls, List.of("setObject"));
		}

		Assert.assertEquals(calls, List.of("setObject", "close"));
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
