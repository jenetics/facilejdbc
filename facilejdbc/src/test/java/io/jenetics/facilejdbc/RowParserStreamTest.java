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
import static io.jenetics.facilejdbc.Param.value;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class RowParserStreamTest {

	private static final Query SELECT = Query.of(
		"SELECT id FROM sample ORDER BY id"
	);

	@Test(dataProvider = "sizes")
	public void parallelStreamPreservesRowsAndOrder(final int size)
		throws SQLException
	{
		try (var conn = connection(size);
			var stream = SELECT.as(RowParser.int32(1).stream(), conn))
		{
			assertThat(stream.parallel().map(i -> i*2).toList()).isEqualTo(
				IntStream.range(0, size).map(i -> i*2).boxed().toList()
			);
		}
	}

	@DataProvider
	public Object[][] sizes() {
		return new Object[][] {{0}, {1}, {2}, {4096}};
	}

	@Test
	public void sequentialStreamRemainsLazy() throws SQLException {
		final var parsed = new AtomicInteger();
		final RowParser<Integer> parser = (row, _) -> {
			parsed.incrementAndGet();
			return row.getInt(1);
		};

		try (var conn = connection(3);
			var stream = SELECT.as(parser.stream(), conn))
		{
			assertThat(stream.isParallel()).isFalse();
			assertThat(parsed.get()).isEqualTo(0);
			assertThat(stream.findFirst().orElseThrow())
				.isEqualTo(Integer.valueOf(0));
			assertThat(parsed.get()).isEqualTo(1);
		}
	}

	@Test
	public void closingParallelStreamReleasesJdbcResources()
		throws SQLException
	{
		final var resultSet = new AtomicReference<ResultSet>();
		try (var conn = connection(4096)) {
			final var stream = SELECT.as((rs, connection) -> {
				resultSet.set(rs);
				return RowParser.int32(1).stream().parse(rs, connection);
			}, conn);
			final var statement = resultSet.get().getStatement();

			try (stream) {
				assertThat(stream.parallel().limit(2).toList())
					.isEqualTo(List.of(0, 1));
			}

			assertThat(resultSet.get().isClosed()).isTrue();
			assertThat(statement.isClosed()).isTrue();
			assertThat(conn.isClosed()).isFalse();
		}
	}

	@Test
	public void parallelStreamPreservesNullValues() throws SQLException {
		final RowParser<Integer> parser = (row, _) -> {
			final int id = row.getInt(1);
			return id%2 == 0 ? null : id;
		};
		try (var conn = connection(3);
			var stream = SELECT.as(parser.stream(), conn))
		{
			assertThat(stream.parallel().toList())
				.isEqualTo(Arrays.asList(null, 1, null));
		}
	}

	@Test
	public void parallelStreamWrapsParserFailure() throws SQLException {
		final var failure = new SQLException("Parsing failed");
		final RowParser<Integer> parser = (row, _) -> {
			if (row.getInt(1) == 1) {
				throw failure;
			}
			return row.getInt(1);
		};
		try (var conn = connection(3);
			var stream = SELECT.as(parser.stream(), conn))
		{
			final var thrown = catchThrowableOfType(UncheckedSQLException.class,
				() -> stream.parallel().toList());
			assertThat((Throwable)thrown.getCause()).isSameAs(failure);
		}
	}

	private static Connection connection(final int size) throws SQLException {
		final var resource = Lifecycle.Value.of(DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		), Connection::close);
		resource.trying(conn -> {
			Query.of("CREATE TABLE sample(id INTEGER)").execute(conn);
			Query.of("INSERT INTO sample VALUES(:id)").executeUpdate(Batch.of(
				IntStream.range(0, size)
					.mapToObj(i -> List.of(value("id", i)))
					.toList()
			), conn);
		});
		return resource.get();
	}

}
