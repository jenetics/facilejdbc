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

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class RowParserTest {

	private static final Query SCALARS = Query.of("""
		SELECT CAST(-12 AS TINYINT) AS b, CAST(32000 AS SMALLINT) AS s,
		       123456 AS i, CAST(6000000000 AS BIGINT) AS l,
		       CAST(1.25 AS REAL) AS f, CAST(2.5 AS DOUBLE) AS d,
		       CAST(42.50 AS DECIMAL(8,2)) AS amount, TRUE AS flag, 'text' AS name
		FROM (VALUES(0))
		""");
	private static final Query LABELS = Query.of("""
		SELECT label FROM (VALUES(1,'b'),(2,'a'),(3,'b')) AS t(ord,label)
		ORDER BY ord
		""");
	private static final Query PERSON = Query.of(
		"SELECT 7 AS id, 'seven' AS name FROM (VALUES(0))"
	);

	public record Person(int id, String name) {}

	@Test(dataProvider = "scalarParsers")
	public void namedAndIndexedParsersReadCorrectTypedColumn(
		final RowParser<?> named,
		final RowParser<?> indexed,
		final Object expected
	) throws SQLException {
		try (var conn = connection()) {
			Assert.assertEquals(SCALARS.as(named.single(), conn), expected);
			Assert.assertEquals(SCALARS.as(indexed.single(), conn), expected);
		}
	}

	@DataProvider
	public Object[][] scalarParsers() {
		return new Object[][] {
			{RowParser.int8("b"), RowParser.int8(1), (byte)-12},
			{RowParser.int16("s"), RowParser.int16(2), (short)32000},
			{RowParser.int32("i"), RowParser.int32(3), 123456},
			{RowParser.int64("l"), RowParser.int64(4), 6000000000L},
			{RowParser.float32("f"), RowParser.float32(5), 1.25f},
			{RowParser.float64("d"), RowParser.float64(6), 2.5},
			{RowParser.decimal("amount"), RowParser.decimal(7), new BigDecimal("42.50")},
			{RowParser.bool("flag"), RowParser.bool(8), true},
			{RowParser.string("name"), RowParser.string(9), "text"}
		};
	}

	@Test(dataProvider = "scalarParsers")
	public void optionalColumnsByNameAndIndex(
		final RowParser<?> named,
		final RowParser<?> indexed,
		final Object expected
	) throws SQLException {
		final var nulls = Query.of("""
			SELECT CAST(NULL AS TINYINT) AS b, CAST(NULL AS SMALLINT) AS s,
			       CAST(NULL AS INTEGER) AS i, CAST(NULL AS BIGINT) AS l,
			       CAST(NULL AS REAL) AS f, CAST(NULL AS DOUBLE) AS d,
			       CAST(NULL AS DECIMAL(8,2)) AS amount, CAST(NULL AS BOOLEAN) AS flag,
			       CAST(NULL AS VARCHAR(20)) AS name
			FROM (VALUES(0))
			""");
		try (var conn = connection()) {
			for (var parser : List.of(named, indexed)) {
				final var optional = parser.optional().single();
				Assert.assertEquals(SCALARS.as(optional, conn), Optional.of(expected));
				Assert.assertTrue(nulls.as(optional, conn).isEmpty());
			}
		}
	}

	@Test(dataProvider = "typedParsers")
	public void typedColumnsPreserveValuesAndNulls(
		final RowParser<?> named,
		final RowParser<?> indexed,
		final Object expected
	) throws SQLException {
		final var query = Query.of("""
			SELECT local_stamp, event_stamp, event_time, event_id FROM (VALUES
				(1, TIMESTAMP '2024-06-07 12:34:56.123456',
				    TIMESTAMP '2024-06-07 12:34:56.654321+05:30',
				    TIME '03:04:05.123456-03:30',
				    CAST('01234567-89ab-cdef-0123-456789abcdef' AS UUID)),
				(2, NULL, NULL, NULL, NULL)
			) AS t(ord, local_stamp, event_stamp, event_time, event_id) ORDER BY ord
			""");
		try (var conn = connection()) {
			final var values = Arrays.asList(expected, null);
			Assert.assertEquals(query.as(named.list(), conn), values);
			Assert.assertEquals(query.as(indexed.list(), conn), values);
		}
	}

	@DataProvider
	public Object[][] typedParsers() {
		return new Object[][] {
			{RowParser.localDateTime("local_stamp"), RowParser.localDateTime(1),
				LocalDateTime.parse("2024-06-07T12:34:56.123456")},
			{RowParser.offsetDateTime("event_stamp"), RowParser.offsetDateTime(2),
				OffsetDateTime.parse("2024-06-07T12:34:56.654321+05:30")},
			{RowParser.offsetTime("event_time"), RowParser.offsetTime(3),
				OffsetTime.parse("03:04:05.123456-03:30")},
			{RowParser.uuid("event_id"), RowParser.uuid(4),
				UUID.fromString("01234567-89ab-cdef-0123-456789abcdef")}
		};
	}

	@Test
	public void optionalPreservesZeroFalseAndRowCount() throws SQLException {
		final var query = Query.of("""
			SELECT n, flag FROM (VALUES(1, NULL, NULL), (2, 0, FALSE), (3, 7, TRUE))
			AS t(ord, n, flag) ORDER BY ord
			""");
		final var numbers = RowParser.int32("n");
		final var flags = RowParser.bool(2);
		try (var conn = connection()) {
			Assert.assertEquals(query.as(numbers.optional().list(), conn),
				List.of(Optional.empty(), Optional.of(0), Optional.of(7)));
			Assert.assertEquals(query.as(flags.optional().list(), conn),
				List.of(Optional.empty(), Optional.of(false), Optional.of(true)));
			Assert.assertEquals(query.as(RowParser.optional("n", Integer.class).list(), conn),
				List.of(Optional.empty(), Optional.of(0), Optional.of(7)));
			Assert.assertEquals(query.as(RowParser.optional(2, Boolean.class).list(), conn),
				List.of(Optional.empty(), Optional.of(false), Optional.of(true)));
			Assert.expectThrows(SQLException.class, () ->
				query.as(RowParser.optional("missing", String.class).first(), conn));
			Assert.assertEquals(query.as(numbers.list(), conn), List.of(0, 0, 7));
			Assert.assertEquals(query.as(flags.list(), conn), List.of(false, false, true));
			Assert.assertEquals(query.as(numbers.optional().firstOpt(), conn),
				Optional.of(Optional.empty()));
			Assert.expectThrows(SQLException.class, () -> query.as(numbers.optional().single(), conn));
		}
	}

	@Test
	public void optionalUsesTheComposedValueAndPropagatesErrors() throws SQLException {
		final var query = Query.of("VALUES (7, CAST(NULL AS VARCHAR(20)))");
		final var person = RowParser.compose(Person::new, RowParser.int32(1), RowParser.string(2));
		try (var conn = connection()) {
			Assert.assertEquals(query.as(person.optional().single(), conn),
				Optional.of(new Person(7, null)));
			Assert.expectThrows(SQLException.class, () ->
				query.as(RowParser.string("missing").optional().single(), conn));
			final var failure = new SQLException("Parsing failed");
			final RowParser<String> broken = (_, _) -> { throw failure; };
			Assert.assertSame(Assert.expectThrows(SQLException.class, () ->
				query.as(broken.optional().single(), conn)), failure);
		}
	}

	@Test
	public void typedScalarParsersSelectDefaultIndexOrName() throws SQLException {
		final var query = Query.of("SELECT 'first' AS name, 42 AS id FROM (VALUES(0))");
		try (var conn = connection()) {
			Assert.assertEquals(query.as(RowParser.scalar(String.class).single(), conn), "first");
			Assert.assertEquals(query.as(RowParser.scalar(2, Integer.class).single(), conn), Integer.valueOf(42));
			Assert.assertEquals(query.as(RowParser.scalar("id", Integer.class).single(), conn), Integer.valueOf(42));
		}
	}

	@Test
	public void emptyResultVariants() throws SQLException {
		final var query = Query.of("SELECT label FROM (VALUES(1,'b')) AS t(ord,label) WHERE ord < 0");
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			Assert.expectThrows(NoSuchElementException.class, () -> query.as(parser.single(), conn));
			Assert.expectThrows(NoSuchElementException.class, () -> query.as(parser.first(), conn));
			Assert.assertNull(query.as(parser.singleNull(), conn));
			Assert.assertNull(query.as(parser.firstNull(), conn));
			Assert.assertTrue(query.as(parser.singleOpt(), conn).isEmpty());
			Assert.assertTrue(query.as(parser.firstOpt(), conn).isEmpty());
		}
	}

	@Test
	public void oneRowResultVariants() throws SQLException {
		final var parser = RowParser.string("name");
		try (var conn = connection()) {
			Assert.assertEquals(PERSON.as(parser.single(), conn), "seven");
			Assert.assertEquals(PERSON.as(parser.singleNull(), conn), "seven");
			Assert.assertEquals(PERSON.as(parser.singleOpt(), conn), Optional.of("seven"));
			Assert.assertEquals(PERSON.as(parser.first(), conn), "seven");
			Assert.assertEquals(PERSON.as(parser.firstNull(), conn), "seven");
			Assert.assertEquals(PERSON.as(parser.firstOpt(), conn), Optional.of("seven"));
		}
	}

	@Test
	public void singleVariantsRejectAdditionalRowsEvenWhenFirstIsNull() throws SQLException {
		final var parser = RowParser.string(1);
		final var nullFirst = Query.of("""
			SELECT label FROM (VALUES(1,NULL),(2,'a')) AS t(ord,label) ORDER BY ord
			""");
		try (var conn = connection()) {
			for (var query : List.of(LABELS, nullFirst)) {
				for (var strict : List.of(parser.single(), parser.singleNull(), parser.singleOpt())) {
					final var error = Assert.expectThrows(SQLException.class, () -> query.as(strict, conn));
					Assert.assertEquals(error.getSQLState(), "21000");
				}
			}
			Assert.assertNull(nullFirst.as(parser.first(), conn));
			Assert.assertNull(nullFirst.as(parser.firstNull(), conn));
			Assert.assertTrue(nullFirst.as(parser.firstOpt(), conn).isEmpty());
		}
	}

	@DataProvider
	public Object[][] firstParsers() {
		final var parser = RowParser.string(1);
		return new Object[][] {
			{parser.first(), "b"},
			{parser.firstNull(), "b"},
			{parser.firstOpt(), Optional.of("b")}
		};
	}

	@Test(dataProvider = "firstParsers")
	public void firstVariantsLeaveCursorOnFirstRow(
		final ResultSetParser<?> first,
		final Object expected
	) throws SQLException {
		try (var conn = connection();
			var stmt = conn.createStatement();
			var rs = stmt.executeQuery(LABELS.sql()))
		{
			Assert.assertEquals(first.parse(rs, conn), expected);
			Assert.assertTrue(rs.next());
			Assert.assertEquals(rs.getString(1), "a");
		}
	}

	@DataProvider
	public Object[][] emptyResults() { return new Object[][] {{true}, {false}}; }

	@Test
	public void nullableRowsRemainDistinctFromAbsentRows() throws SQLException {
		final var query = Query.of("VALUES(CAST(NULL AS VARCHAR(20)))");
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			Assert.assertNull(query.as(parser.single(), conn));
			Assert.assertNull(query.as(parser.singleNull(), conn));
			Assert.assertEquals(query.as(parser.singleOpt(), conn), Optional.empty());
			Assert.assertEquals(query.as(parser.list(), conn), Collections.singletonList(null));
		}
	}

	@Test
	public void orderedCollectionsRetainDuplicatesAndUseFreshContainers() throws SQLException {
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			final var first = LABELS.as(parser.collection(ArrayList::new), conn);
			final var second = LABELS.as(parser.collection(ArrayList::new), conn);
			Assert.assertNotSame(first, second);
			Assert.assertEquals(first, List.of("b", "a", "b"));
			first.clear();
			Assert.assertEquals(second, List.of("b", "a", "b"));
			Assert.assertEquals(LABELS.as(parser.array(String.class), conn), new String[]{"b", "a", "b"});
			final var immutable = LABELS.as(parser.unmodifiableList(), conn);
			Assert.assertEquals(immutable, List.of("b", "a", "b"));
			Assert.expectThrows(UnsupportedOperationException.class, () -> immutable.add("c"));
			final var orderedSet = LABELS.as(parser.collection(LinkedHashSet::new), conn);
			Assert.assertEquals(new ArrayList<>(orderedSet), List.of("b", "a"));
		}
	}

	@Test
	public void setParsersDeduplicateAndRespectMutability() throws SQLException {
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			final var mutable = LABELS.as(parser.set(), conn);
			Assert.assertEquals(mutable, Set.of("a", "b"));
			Assert.assertTrue(mutable.add("c"));
			final var immutable = LABELS.as(parser.unmodifiableSet(), conn);
			Assert.assertEquals(immutable, Set.of("a", "b"));
			Assert.expectThrows(UnsupportedOperationException.class, () -> immutable.add("c"));
		}
	}

	@Test
	public void defaultRecordParserIsSharedAcrossQueriesAndIsolatedFromOverrides()
		throws SQLException
	{
		final var parser = RowParser.record(Person.class);
		final var renamed = Records.parserWithColumnNames(
			Person.class, Map.of("name", "alias")
		);
		final var custom = Records.parserWithFields(
			Person.class, Map.of("name", RowParser.string("alias").map(name -> name + "!"))
		);
		final var query = Query.of("""
			SELECT 'eight' AS name, 'other' AS alias, 8 AS id FROM (VALUES(0))
			""");

		try (var conn = connection()) {
			Assert.assertEquals(PERSON.as(parser.single(), conn), new Person(7, "seven"));
			Assert.assertEquals(query.as(renamed.single(), conn), new Person(8, "other"));
			Assert.assertEquals(query.as(custom.single(), conn), new Person(8, "other!"));
			Assert.assertSame(Records.parser(Person.class), parser);
			Assert.assertEquals(query.as(parser.single(), conn), new Person(8, "eight"));
		}
	}

	@Test
	public void compositionAndStoredParsersPreserveFieldOrder() throws SQLException {
		final var binary = RowParser.compose(Person::new, RowParser.int32("id"), RowParser.string("name"));
		final var fields = RowParser.compose(values -> new Person((Integer)values[0], (String)values[1]),
			RowParser.int32("id"), RowParser.string("name"));
		try (var conn = connection()) {
			final var expected = new Person(7, "seven");
			Assert.assertEquals(PERSON.as(binary.single(), conn), expected);
			Assert.assertEquals(PERSON.as(fields.single(), conn), expected);
			Assert.assertEquals(PERSON.as(RowParser.record(Person.class).single(), conn), expected);
			Assert.assertEquals(PERSON.as(binary.stored("id").single(), conn), new Stored<>(7L, expected));
		}
	}

	@Test
	public void connectionAwareMappingAndFlatMappingShareContext() throws SQLException {
		try (var conn = connection()) {
			final var parser = RowParser.int32("id").map((id, context) -> {
				Assert.assertSame(context, conn);
				return id;
			}).flatMap(id -> RowParser.string("name").map(name -> new Person(id, name)));
			Assert.assertEquals(PERSON.as(parser.single(), conn), new Person(7, "seven"));
		}
	}

	@Test
	public void failedSourceSkipsAllMappingCallbacks() throws SQLException {
		final var failure = new SQLException("Source failed");
		final var calls = new AtomicInteger();
		final RowParser<String> source = (_, _) -> { throw failure; };
		final List<RowParser<?>> parsers = List.of(
			source.map(value -> { calls.incrementAndGet(); return value; }),
			source.map((value, _) -> { calls.incrementAndGet(); return value; }),
			source.flatMap(_ -> { calls.incrementAndGet(); return RowParser.string(1); })
		);
		try (var conn = connection()) {
			for (var parser : parsers) {
				Assert.assertSame(Assert.expectThrows(SQLException.class,
					() -> PERSON.as(parser.single(), conn)), failure);
			}
		}
		Assert.assertEquals(calls.get(), 0);
	}

	@Test
	public void mapperFailureIsPropagatedUnchanged() throws SQLException {
		final var failure = new SQLException("Mapper failed");
		final var parser = RowParser.int32("id").map(_ -> { throw failure; });
		try (var conn = connection()) {
			Assert.assertSame(Assert.expectThrows(SQLException.class,
				() -> PERSON.as(parser.single(), conn)), failure);
		}
	}

	@Test(dataProvider = "emptyResults")
	public void temporalConversionsPreserveNulls(final boolean nulls) throws SQLException {
		final var date = nulls ? null : LocalDate.of(2024, 1, 2);
		final var stamp = nulls ? null : Timestamp.valueOf("2024-01-02 03:04:05.123456");
		final var query = Query.of("""
			SELECT CAST(:date AS DATE) AS d, CAST(:stamp AS TIMESTAMP(6)) AS t
			FROM (VALUES(0))
			""").on(Param.value("date", date), Param.value("stamp", stamp));
		try (var conn = connection()) {
			Assert.assertEquals(query.as(RowParser.date("d").single(), conn), date);
			Assert.assertEquals(query.as(RowParser.date(1).single(), conn), date);
			Assert.assertEquals(query.as(RowParser.timestamp("t").single(), conn), stamp);
			Assert.assertEquals(query.as(RowParser.timestamp(2).single(), conn), stamp);
			Assert.assertEquals(query.as(RowParser.instant("t").single(), conn), nulls ? null : stamp.toInstant());
			Assert.assertEquals(query.as(RowParser.instant(2).single(), conn), nulls ? null : stamp.toInstant());
		}
	}

	@Test
	public void ofColumnsAndCsvHandleNullsAndQuotedText() throws SQLException {
		try (var conn = connection()) {
			final var nullable = Query.of("VALUES(7, CAST(NULL AS VARCHAR(20)))");
			Assert.assertEquals(nullable.as(RowParser.ofColumns(Arrays::asList).single(), conn), Arrays.asList(7, null));
			final var query = Query.of("VALUES(7, CAST(:name AS VARCHAR(100)))")
				.on(Param.value("name", "a,\"quoted\"\r\nline"));
			Assert.assertEquals(query.as(RowParser.csvLine().single(), conn), "\"7\",\"a,\"\"quoted\"\"\r\nline\"");
		}
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", "");
	}

}
