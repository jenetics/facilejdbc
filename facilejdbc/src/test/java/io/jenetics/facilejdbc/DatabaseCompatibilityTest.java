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

import static io.jenetics.facilejdbc.Param.value;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * Checks behavior which depends on the JDBC driver. The tests always run on
 * HSQLDB, and additionally on PostgreSQL if {@code GPX_TEST_JDBC_URL} is set.
 */
public class DatabaseCompatibilityTest {

	private static final String POSTGRES_URL =
		System.getenv("GPX_TEST_JDBC_URL");

	private static final Query INSERT = Query.of(
		"INSERT INTO sample(name, email) VALUES(:name, :email)"
	);

	public record Primitives(int i, long l, double d, boolean b) {}

	public record Optionals(
		Optional<Integer> i,
		Optional<Long> l,
		Optional<Double> d,
		Optional<Boolean> b,
		Optional<String> t,
		Optional<LocalDateTime> ts,
		Optional<UUID> u,
		Optional<?> w,
		OptionalInt oi,
		OptionalLong ol,
		OptionalDouble od
	) {}

	private record Column(
		String type,
		String zero,
		RowParser<?> parser,
		Object value
	) {}

	private static boolean hasPostgres() {
		return POSTGRES_URL != null && !POSTGRES_URL.isBlank();
	}

	@DataProvider
	public Object[][] databases() {
		return hasPostgres()
			? new Object[][] {{"HSQLDB"}, {"PostgreSQL"}}
			: new Object[][] {{"HSQLDB"}};
	}

	@DataProvider
	public Object[][] primitives() {
		final var columns = List.of(
			new Column("INT", "0", RowParser.int8("n"), (byte)0),
			new Column("INT", "0", RowParser.int16("n"), (short)0),
			new Column("INT", "0", RowParser.int32("n"), 0),
			new Column("BIGINT", "0", RowParser.int64("n"), 0L),
			new Column("INT", "0", RowParser.float32("n"), 0F),
			new Column("INT", "0", RowParser.float64("n"), 0D),
			new Column("BOOLEAN", "FALSE", RowParser.bool("n"), false)
		);

		final var result = new ArrayList<Object[]>();
		for (var database : databases()) {
			for (var column : columns) {
				result.add(new Object[] {database[0], column});
			}
		}
		return result.toArray(Object[][]::new);
	}

	@Test(dataProvider = "primitives")
	public void primitiveParsersRejectNull(
		final String database,
		final Column column
	) throws SQLException {
		final var nulls = select(
			"CAST(NULL AS %s) AS n".formatted(column.type())
		);
		final var zeros = select(
			"CAST(%s AS %s) AS n".formatted(column.zero(), column.type())
		);
		final var parser = column.parser();
		try (var conn = connection(database)) {
			final var error = catchThrowableOfType(
				SQLException.class,
				() -> nulls.as(parser.single(), conn)
			);
			assertThat(error.getSQLState()).isEqualTo("22002");
			assertThat(error.getMessage()).contains("column 'n'");
			assertThat(nulls.as(parser.optional().single(), conn))
				.isEqualTo(Optional.empty());
			assertThat(zeros.as(parser.single(), conn))
				.isEqualTo(column.value());
			assertThat(zeros.as(parser.optional().single(), conn))
				.isEqualTo(Optional.of(column.value()));
		}
	}

	@Test(dataProvider = "databases")
	public void recordsSupportPrimitiveComponents(final String database)
		throws SQLException
	{
		final var columns = """
			%s AS i, CAST(2 AS BIGINT) AS l,
			CAST(3 AS DOUBLE PRECISION) AS d, TRUE AS b
			""";
		final var parser = RowParser.record(Primitives.class).single();
		try (var conn = connection(database)) {
			assertThat(select(columns.formatted("1")).as(parser, conn))
				.isEqualTo(new Primitives(1, 2, 3, true));

			final var nulls = select(columns.formatted("CAST(NULL AS INT)"));
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> nulls.as(parser, conn))
				.withMessageContaining("Primitives.i");
		}
	}

	@Test(dataProvider = "databases")
	public void recordsSupportOptionalComponents(final String database)
		throws SQLException
	{
		final var filled = new Optionals(
			Optional.of(0), Optional.of(0L), Optional.of(0.0),
			Optional.of(false), Optional.of(""),
			Optional.of(LocalDateTime.of(2026, 1, 2, 3, 4, 5)),
			Optional.of(new UUID(1, 2)), Optional.of("w"),
			OptionalInt.of(0), OptionalLong.of(0), OptionalDouble.of(0)
		);
		final var empty = new Optionals(
			Optional.empty(), Optional.empty(), Optional.empty(),
			Optional.empty(), Optional.empty(), Optional.empty(),
			Optional.empty(), Optional.empty(),
			OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty()
		);
		final var insert = Query.of("""
			INSERT INTO optionals
			VALUES(:i, :l, :d, :b, :t, :ts, :u, :w, :oi, :ol, :od)
			""");
		final var parser = RowParser.record(Optionals.class).single();
		try (var conn = connection(database)) {
			create(database, conn, """
				optionals(
					i INT, l BIGINT, d DOUBLE PRECISION, b BOOLEAN,
					t VARCHAR(10), ts TIMESTAMP, u UUID, w VARCHAR(10),
					oi INT, ol BIGINT, od DOUBLE PRECISION
				)
				""");
			for (var expected : List.of(filled, empty)) {
				Query.of("DELETE FROM optionals").execute(conn);
				insert.on(expected).execute(conn);
				assertThat(
					Query.of("SELECT * FROM optionals").as(parser, conn)
				).isEqualTo(expected);
			}
		}
	}

	@Test(dataProvider = "databases")
	public void missingNamesAreReportedBeforeExecution(final String database)
		throws SQLException
	{
		final var name = value("name", "a");
		final var batch = Batch.of(List.of(List.of(name)));
		try (var conn = connection(database)) {
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> INSERT.on(name).execute(conn))
				.withMessageContaining("[email]");
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> INSERT.executeBatch(batch, conn))
				.withMessageContaining("[email]");
			assertThat(count("SELECT COUNT(*) FROM sample", conn)).isZero();
		}
	}

	@Test(dataProvider = "databases")
	public void generatedKeysAndValueLists(final String database)
		throws SQLException
	{
		try (var conn = connection(database)) {
			final var insert = INSERT.on(
				value("name", "a"), value("email", Optional.empty())
			);
			final long first = insert.executeInsert(conn).orElseThrow();
			final long second = insert
				.executeInsert(RowParser.int64("id"), conn)
				.orElseThrow();
			assertThat(second).isEqualTo(first + 1);

			final var select = Query
				.of("SELECT COUNT(*) FROM sample WHERE id IN(:ids)")
				.on(Param.values("ids", first, second, second + 1));
			assertThat(select.as(RowParser.int64(1).single(), conn))
				.isEqualTo(2);
			assertThat(
				count("SELECT COUNT(*) FROM sample WHERE email IS NULL", conn)
			).isEqualTo(2);
		}
	}

	@DataProvider
	public Object[][] postgres() {
		return hasPostgres()
			? new Object[][] {{"PostgreSQL"}}
			: new Object[][] {};
	}

	@Test(dataProvider = "postgres")
	public void escapedColonsSupportArraySlices(final String database)
		throws SQLException
	{
		final var query = Query
			.of("SELECT CAST((ARRAY[1, 2, 3])[1\\:2] AS TEXT) WHERE 1 = :one")
			.on(value("one", 1));
		try (var conn = connection(database)) {
			assertThat(query.as(RowParser.string(1).single(), conn))
				.isEqualTo("{1,2}");
		}
	}

	private static Query select(final String columns) {
		return Query.of("SELECT " + columns + " FROM (VALUES(0)) AS t(x)");
	}

	private static long count(final String sql, final Connection conn)
		throws SQLException
	{
		return Query.of(sql).as(RowParser.int64(1).single(), conn);
	}

	private static void create(
		final String database,
		final Connection conn,
		final String table
	) throws SQLException {
		// Don't leave any traces in the external database.
		final var create = database.equals("PostgreSQL")
			? "CREATE TEMPORARY TABLE "
			: "CREATE TABLE ";
		Query.of(create + table).execute(conn);
	}

	private static Connection connection(final String database)
		throws SQLException
	{
		final var conn = database.equals("PostgreSQL")
			? DriverManager.getConnection(POSTGRES_URL)
			: DriverManager.getConnection(
				"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true",
				"SA",
				""
			);
		try {
			create(database, conn, """
				sample(
					id BIGINT GENERATED BY DEFAULT AS IDENTITY,
					name VARCHAR(10), email VARCHAR(10)
				)
				""");
			return conn;
		} catch (SQLException e) {
			try (conn) {
				throw e;
			}
		}
	}

}
