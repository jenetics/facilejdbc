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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.function.SqlFunction;

public class RowTest {

	@Test(dataProvider = "nullableValues")
	public void temporalAccessorsConvertCorrectColumnsAndPreserveNulls(
		final boolean nulls
	) throws SQLException {
		final var date = nulls ? null : LocalDate.of(2024, 6, 7);
		final var time = nulls ? null : LocalTime.of(12, 34, 56);
		final var stamp = nulls
			? null
			: Timestamp.valueOf("2024-06-07 12:34:56.123456");
		final var instant = stamp == null ? null : stamp.toInstant();
		final var query = Query.of("""
			SELECT DATE '1999-01-01' AS ignored_date, CAST(:date AS DATE) AS event_date,
			       TIME '01:02:03' AS ignored_time, CAST(:time AS TIME) AS event_time,
			       TIMESTAMP '1999-01-01 01:02:03' AS ignored_stamp,
			       CAST(:stamp AS TIMESTAMP(6)) AS event_stamp
			FROM (VALUES(0))
			""").on(Param.value("date", date),
				Param.value("time", time == null ? null : Time.valueOf(time)),
				Param.value("stamp", stamp));
		final RowParser<List<?>> parser = (row, _) -> {
			final var values = Arrays.asList(
				row.getLocalDate(2), row.getLocalDate("event_date"),
				row.getLocalTime(4), row.getLocalTime("event_time"),
				row.getInstant(6), row.getInstant("event_stamp"));
			assertThat(row.wasNull()).isEqualTo(nulls);
			return values;
		};
		try (var conn = connection()) {
			assertThat(query.as(parser.single(), conn)).isEqualTo(
				Arrays.asList(date, date, time, time, instant, instant)
			);
		}
	}

	@DataProvider
	public Object[][] nullableValues() {
		return new Object[][] {{false}, {true}};
	}

	@Test(dataProvider = "nullableValues")
	public void typedColumnsByIndexAndLabel(final boolean nulls)
		throws SQLException
	{
		final var local = nulls
			? null
			: LocalDateTime.parse("2024-06-07T12:34:56.123456");
		final var stamp = nulls
			? null
			: OffsetDateTime.parse("2024-06-07T12:34:56.654321+05:30");
		final var time = nulls
			? null
			: OffsetTime.parse("03:04:05.123456-03:30");
		final var id = nulls ? null : UUID.randomUUID();
		final var query = Query.of("""
			SELECT CAST(:local AS TIMESTAMP(6)) AS local_stamp,
			       CAST(:stamp AS TIMESTAMP(6) WITH TIME ZONE) AS event_stamp,
			       CAST(:time AS TIME(6) WITH TIME ZONE) AS event_time,
			       CAST(:id AS UUID) AS event_id
			FROM (VALUES(0))
			""").on(Param.value("local", local), Param.value("stamp", stamp),
				Param.value("time", time), Param.value("id", id));
		final RowParser<List<?>> parser = (row, _) -> Arrays.asList(
			row.getLocalDateTime(1),
			row.getLocalDateTime("local_stamp"),
			row.getOffsetDateTime(2),
			row.getOffsetDateTime("event_stamp"),
			row.getOffsetTime(3),
			row.getOffsetTime("event_time"),
			row.getUUID(4),
			row.getUUID("event_id"),
			row.getOptional(4, UUID.class),
			row.getOptional("local_stamp", LocalDateTime.class)
		);
		try (var conn = connection()) {
			assertThat(query.as(parser.single(), conn)).isEqualTo(
				Arrays.asList(
					local,
					local,
					stamp,
					stamp,
					time,
					time,
					id,
					id,
					Optional.ofNullable(id),
					Optional.ofNullable(local)
				)
			);
		}
	}

	@Test
	public void optionalPreservesZeroAndFalse() throws SQLException {
		final RowParser<List<?>> parser = (row, _) -> List.of(
			row.getOptional(1, Integer.class),
			row.getOptional("flag", Boolean.class),
			row.getOptional(3, Integer.class)
		);
		try (var conn = connection()) {
			final var query = Query.of("""
				SELECT 0, FALSE AS flag, CAST(NULL AS INTEGER) FROM (VALUES(0))
				""");
			assertThat(query.as(parser.single(), conn)).isEqualTo(
				List.of(Optional.of(0), Optional.of(false), Optional.empty())
			);
		}
	}

	@Test
	public void warningsFollowTheCurrentRow() throws SQLException {
		final var first = new SQLWarning("First warning");
		final var second = new SQLWarning("Second warning");
		first.setNextWarning(second);
		final var calls = new AtomicInteger();
		final var rs = (ResultSet)Proxy.newProxyInstance(
			ResultSet.class.getClassLoader(),
			new Class<?>[]{ResultSet.class},
			(_, method, _) -> {
				assertThat(method.getName()).isEqualTo("getWarnings");
				return calls.getAndIncrement() == 0 ? first : null;
			}
		);
		final var row = ResultSetRow.of(rs);
		final var parser = RowParser.warnings();
		final var warnings = parser.parse(row, null);
		assertThat((Throwable)warnings).isSameAs(first);
		assertThat((Throwable)warnings.getNextWarning()).isSameAs(second);
		assertThat((Throwable)parser.parse(row, null)).isNull();
	}

	@Test(dataProvider = "accessors")
	public void getterFailureIsPropagatedBeforeConversion(
		final SqlFunction<Row, ?> accessor
	) {
		final var failure = new SQLException("Result set read failed");
		final var reads = new AtomicInteger();
		final var rs = (ResultSet)Proxy.newProxyInstance(
			ResultSet.class.getClassLoader(),
			new Class<?>[]{ResultSet.class},
			(_, _, _) -> {
				reads.incrementAndGet();
				throw failure;
			}
		);
		final Row row = ResultSetRow.of(rs);
		assertThatThrownBy(() -> accessor.apply(row))
			.isSameAs(failure);
		assertThat(reads.get()).isEqualTo(1);
	}

	@DataProvider
	public Object[][] accessors() {
		return new Object[][] {
			{(SqlFunction<Row, ?>)row -> row.getLocalDate(2)},
			{(SqlFunction<Row, ?>)row -> row.getLocalTime("event_time")},
			{(SqlFunction<Row, ?>)row -> row.getInstant(6)},
			{(SqlFunction<Row, ?>)row -> row.getLocalDateTime(1)},
			{(SqlFunction<Row, ?>)row -> row.getOffsetDateTime("event_stamp")},
			{(SqlFunction<Row, ?>)row -> row.getOffsetTime(3)},
			{(SqlFunction<Row, ?>)row -> row.getUUID("event_id")},
			{(SqlFunction<Row, ?>)row -> row.getOptional(4, UUID.class)},
			{(SqlFunction<Row, ?>)Row::getWarnings}
		};
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		);
	}

}
