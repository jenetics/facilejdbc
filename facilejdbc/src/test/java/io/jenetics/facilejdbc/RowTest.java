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

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.function.SqlFunction;

public class RowTest {

	@Test(dataProvider = "nullableValues")
	public void temporalAccessorsConvertCorrectColumnsAndPreserveNulls(final boolean nulls)
		throws SQLException
	{
		final var date = nulls ? null : LocalDate.of(2024, 6, 7);
		final var time = nulls ? null : LocalTime.of(12, 34, 56);
		final var stamp = nulls ? null : Timestamp.valueOf("2024-06-07 12:34:56.123456");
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
		final RowParser<List<?>> parser = (row, conn) -> {
			final var values = Arrays.asList(
				row.getLocalDate(2), row.getLocalDate("event_date"),
				row.getLocalTime(4), row.getLocalTime("event_time"),
				row.getInstant(6), row.getInstant("event_stamp"));
			Assert.assertEquals(row.wasNull(), nulls);
			return values;
		};
		try (var conn = connection()) {
			Assert.assertEquals(query.as(parser.single(), conn),
				Arrays.asList(date, date, time, time, instant, instant));
		}
	}

	@DataProvider
	public Object[][] nullableValues() { return new Object[][] {{false}, {true}}; }

	@Test(dataProvider = "temporalAccessors")
	public void getterFailureIsPropagatedBeforeConversion(final SqlFunction<Row, ?> accessor) {
		final var failure = new SQLException("Result set read failed");
		final var reads = new AtomicInteger();
		final var rs = (ResultSet)Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
			new Class<?>[]{ResultSet.class}, (proxy, method, args) -> {
				reads.incrementAndGet();
				throw failure;
			});
		final Row row = ResultSetRow.of(rs);
		Assert.assertSame(Assert.expectThrows(SQLException.class,
			() -> accessor.apply(row)), failure);
		Assert.assertEquals(reads.get(), 1);
	}

	@DataProvider
	public Object[][] temporalAccessors() {
		return new Object[][] {
			{(SqlFunction<Row, ?>)row -> row.getLocalDate(2)},
			{(SqlFunction<Row, ?>)row -> row.getLocalTime("event_time")},
			{(SqlFunction<Row, ?>)row -> row.getInstant(6)}
		};
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", "");
	}

}
