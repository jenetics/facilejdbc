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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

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
			assertThat(SCALARS.as(named.single(), conn)).isEqualTo(expected);
			assertThat(SCALARS.as(indexed.single(), conn)).isEqualTo(expected);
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
			{
				RowParser.decimal("amount"), RowParser.decimal(7),
				new BigDecimal("42.50")
			},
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
				assertThat(SCALARS.as(optional, conn))
					.isEqualTo(Optional.of(expected));
				assertThat(nulls.as(optional, conn))
					.isEqualTo(Optional.empty());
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
			assertThat(query.as(named.list(), conn)).isEqualTo(values);
			assertThat(query.as(indexed.list(), conn)).isEqualTo(values);
		}
	}

	@DataProvider
	public Object[][] typedParsers() {
		return new Object[][] {
			{
				RowParser.localDateTime("local_stamp"),
				RowParser.localDateTime(1),
				LocalDateTime.parse("2024-06-07T12:34:56.123456")
			},
			{
				RowParser.offsetDateTime("event_stamp"),
				RowParser.offsetDateTime(2),
				OffsetDateTime.parse("2024-06-07T12:34:56.654321+05:30")
			},
			{
				RowParser.offsetTime("event_time"), RowParser.offsetTime(3),
				OffsetTime.parse("03:04:05.123456-03:30")
			},
			{
				RowParser.uuid("event_id"), RowParser.uuid(4),
				UUID.fromString("01234567-89ab-cdef-0123-456789abcdef")
			}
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
			assertThat(query.as(numbers.optional().list(), conn)).isEqualTo(
				List.of(Optional.empty(), Optional.of(0), Optional.of(7))
			);
			assertThat(query.as(flags.optional().list(), conn)).isEqualTo(
				List.of(Optional.empty(), Optional.of(false), Optional.of(true))
			);
			assertThat(
				query.as(RowParser.optional("n", Integer.class).list(), conn)
			).isEqualTo(
				List.of(Optional.empty(), Optional.of(0), Optional.of(7))
			);
			assertThat(
				query.as(RowParser.optional(2, Boolean.class).list(), conn)
			).isEqualTo(
				List.of(Optional.empty(), Optional.of(false), Optional.of(true))
			);
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(
					RowParser.optional("missing", String.class).first(), conn
				));
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(numbers.list(), conn))
				.withMessageContaining("column 'n'");
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(flags.list(), conn))
				.withMessageContaining("column '2'");
			assertThat(query.as(numbers.optional().firstOpt(), conn))
				.isEqualTo(Optional.of(Optional.empty()));
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(numbers.optional().single(), conn));
		}
	}

	@Test(dataProvider = "primitiveParsers")
	public void primitiveParsersRejectNull(
		final RowParser<?> parser,
		final Object zero
	) throws SQLException {
		final var nulls = Query.of(
			"SELECT CAST(NULL AS INT) AS n FROM (VALUES(0))"
		);
		final var zeros = Query.of("SELECT 0 AS n FROM (VALUES(0))");
		try (var conn = connection()) {
			final var error = catchThrowableOfType(
				SQLException.class,
				() -> nulls.as(parser.map(v -> v).single(), conn)
			);
			assertThat(error.getSQLState()).isEqualTo("22002");
			assertThat(nulls.as(parser.optional().single(), conn))
				.isEqualTo(Optional.empty());
			assertThat(zeros.as(parser.single(), conn)).isEqualTo(zero);
			assertThat(zeros.as(parser.optional().single(), conn))
				.isEqualTo(Optional.of(zero));
		}
	}

	@DataProvider
	public Object[][] primitiveParsers() {
		return new Object[][] {
			{RowParser.int8("n"), (byte)0}, {RowParser.int8(1), (byte)0},
			{RowParser.int16("n"), (short)0}, {RowParser.int16(1), (short)0},
			{RowParser.int32("n"), 0}, {RowParser.int32(1), 0},
			{RowParser.int64("n"), 0L}, {RowParser.int64(1), 0L},
			{RowParser.float32("n"), 0F}, {RowParser.float32(1), 0F},
			{RowParser.float64("n"), 0D}, {RowParser.float64(1), 0D},
			{RowParser.bool("n"), false}, {RowParser.bool(1), false}
		};
	}

	public record Primitives(
		byte int8,
		short int16,
		int int32,
		long int64,
		float float32,
		double float64,
		boolean flag
	) {}

	public record Nullable(Integer id, String name) {}

	@Test
	public void recordsSupportAllPrimitiveComponents() throws SQLException {
		final var query = Query.of("""
			SELECT CAST(1 AS TINYINT) AS int8, CAST(2 AS SMALLINT) AS int16,
			       CAST(3 AS INTEGER) AS int32, CAST(4 AS BIGINT) AS int64,
			       CAST(5 AS DOUBLE) AS float32, CAST(6 AS DOUBLE) AS float64,
			       TRUE AS flag
			FROM (VALUES(0))
			""");
		final var parser = Records.parserWithFields(
			Primitives.class,
			Map.of(
				"int8", RowParser.int8("int8"),
				"int16", RowParser.int16("int16"),
				"float32", RowParser.float32("float32")
			)
		);
		try (var conn = connection()) {
			assertThat(query.as(parser.single(), conn))
				.isEqualTo(new Primitives((byte)1, (short)2, 3, 4, 5, 6, true));
		}
	}

	@Test
	public void primitiveRecordComponentsRejectNull() throws SQLException {
		final var query = Query.of("""
			SELECT CAST(NULL AS INT) AS id, 'x' AS name FROM (VALUES(0))
			""");
		final var custom = Records.<Person>parserWithFields(
			Person.class,
			Map.of("id", RowParser.scalar("id", Integer.class))
		);
		try (var conn = connection()) {
			for (var parser : List.of(RowParser.record(Person.class), custom)) {
				assertThatExceptionOfType(SQLException.class)
					.isThrownBy(() -> query.as(parser.single(), conn))
					.withMessageContaining("Person.id")
					.withMessageContaining("column 'id'");
			}
			assertThat(
				query.as(RowParser.record(Nullable.class).single(), conn)
			).isEqualTo(new Nullable(null, "x"));
		}
	}

	public record Optionals<T>(
		Optional<Integer> number,
		Optional<String> text,
		Optional<Boolean> flag,
		Optional<LocalDateTime> stamp,
		Optional<?> wild,
		Optional<T> generic
	) {}

	@Test
	public void recordsSupportOptionalComponents() throws SQLException {
		final var stamp = LocalDateTime.of(2026, 12, 23, 1, 2, 3);
		final var filled = new Optionals<>(
			Optional.of(0), Optional.of(""), Optional.of(false),
			Optional.of(stamp), Optional.of("a"), Optional.of("b")
		);
		final var empty = new Optionals<String>(
			Optional.empty(), Optional.empty(), Optional.empty(),
			Optional.empty(), Optional.empty(), Optional.empty()
		);
		final var insert = Query.of("""
			INSERT INTO optionals
			VALUES(:number, :text, :flag, :stamp, :wild, :generic)
			""");
		final var select = Query.of("SELECT * FROM optionals");
		final var parser = RowParser.record(Optionals.class).single();
		try (var conn = connection()) {
			Query.of("""
				CREATE TABLE optionals(
					number INT, text VARCHAR(10), flag BOOLEAN,
					stamp TIMESTAMP, wild VARCHAR(10), generic VARCHAR(10)
				)
				""").execute(conn);
			// Records can be written and read without explicit fields.
			for (var expected : List.of(filled, empty)) {
				Query.of("DELETE FROM optionals").execute(conn);
				insert.on(expected).execute(conn);
				assertThat(select.as(parser, conn)).isEqualTo(expected);
			}
		}
	}

	public record OptionalName(int id, Optional<String> name) {}

	@Test
	public void optionalComponentsSupportColumnNamesAndCustomFields()
		throws SQLException
	{
		final var query = Query.of("""
			SELECT 1 AS id, 'a' AS name, CAST(NULL AS VARCHAR(9)) AS alias
			FROM (VALUES(0))
			""");
		final var renamed = Records.<OptionalName>parserWithColumnNames(
			OptionalName.class, Map.of("name", "alias")
		);
		final var custom = Records.<OptionalName>parserWithFields(
			OptionalName.class,
			Map.of(
				"name",
				RowParser.string("name").map(n -> Optional.of(n + "!"))
			)
		);
		final var missing = Records.<OptionalName>parserWithColumnNames(
			OptionalName.class, Map.of("name", "missing")
		);
		try (var conn = connection()) {
			assertThat(query.as(renamed.single(), conn))
				.isEqualTo(new OptionalName(1, Optional.empty()));
			assertThat(query.as(custom.single(), conn))
				.isEqualTo(new OptionalName(1, Optional.of("a!")));
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(missing.single(), conn));
		}
	}

	@Test
	public void optionalUsesTheComposedValueAndPropagatesErrors()
		throws SQLException
	{
		final var query = Query.of("VALUES (7, CAST(NULL AS VARCHAR(20)))");
		final var person = RowParser.compose(
			Person::new, RowParser.int32(1), RowParser.string(2)
		);
		try (var conn = connection()) {
			assertThat(query.as(person.optional().single(), conn))
				.isEqualTo(Optional.of(new Person(7, null)));
			assertThatExceptionOfType(SQLException.class)
				.isThrownBy(() -> query.as(
					RowParser.string("missing").optional().single(), conn
				));
			final var failure = new SQLException("Parsing failed");
			final RowParser<String> broken = (_, _) -> { throw failure; };
			assertThatThrownBy(() -> query.as(broken.optional().single(), conn))
				.isSameAs(failure);
		}
	}

	@Test
	public void typedScalarParsersSelectDefaultIndexOrName()
		throws SQLException
	{
		final var query = Query.of(
			"SELECT 'first' AS name, 42 AS id FROM (VALUES(0))"
		);
		try (var conn = connection()) {
			assertThat(query.as(RowParser.scalar(String.class).single(), conn))
				.isEqualTo("first");
			assertThat(
				query.as(RowParser.scalar(2, Integer.class).single(), conn)
			).isEqualTo(Integer.valueOf(42));
			assertThat(
				query.as(RowParser.scalar("id", Integer.class).single(), conn)
			).isEqualTo(Integer.valueOf(42));
		}
	}

	@Test
	public void emptyResultVariants() throws SQLException {
		final var query = Query.of(
			"SELECT label FROM (VALUES(1,'b')) AS t(ord,label) WHERE ord < 0"
		);
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			assertThatExceptionOfType(NoSuchElementException.class)
				.isThrownBy(() -> query.as(parser.single(), conn));
			assertThatExceptionOfType(NoSuchElementException.class)
				.isThrownBy(() -> query.as(parser.first(), conn));
			assertThat(query.as(parser.singleNull(), conn)).isNull();
			assertThat(query.as(parser.firstNull(), conn)).isNull();
			assertThat(query.as(parser.singleOpt(), conn)).isEmpty();
			assertThat(query.as(parser.firstOpt(), conn)).isEmpty();
		}
	}

	@Test
	public void oneRowResultVariants() throws SQLException {
		final var parser = RowParser.string("name");
		try (var conn = connection()) {
			assertThat(PERSON.as(parser.single(), conn)).isEqualTo("seven");
			assertThat(PERSON.as(parser.singleNull(), conn)).isEqualTo("seven");
			assertThat(PERSON.as(parser.singleOpt(), conn))
				.isEqualTo(Optional.of("seven"));
			assertThat(PERSON.as(parser.first(), conn)).isEqualTo("seven");
			assertThat(PERSON.as(parser.firstNull(), conn)).isEqualTo("seven");
			assertThat(PERSON.as(parser.firstOpt(), conn))
				.isEqualTo(Optional.of("seven"));
		}
	}

	@Test
	public void singleVariantsRejectAdditionalRowsEvenWhenFirstIsNull()
		throws SQLException
	{
		final var parser = RowParser.string(1);
		final var nullFirst = Query.of("""
			SELECT label FROM (VALUES(1,NULL),(2,'a')) AS t(ord,label) ORDER BY ord
			""");
		try (var conn = connection()) {
			for (var query : List.of(LABELS, nullFirst)) {
				for (
					var strict : List.of(
						parser.single(), parser.singleNull(), parser.singleOpt()
					)
				) {
					final var error = catchThrowableOfType(
						SQLException.class, () -> query.as(strict, conn)
					);
					assertThat(error.getSQLState()).isEqualTo("21000");
				}
			}
			assertThat(nullFirst.as(parser.first(), conn)).isNull();
			assertThat(nullFirst.as(parser.firstNull(), conn)).isNull();
			assertThat(nullFirst.as(parser.firstOpt(), conn)).isEmpty();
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
			assertThat(first.parse(rs, conn)).isEqualTo(expected);
			assertThat(rs.next()).isTrue();
			assertThat(rs.getString(1)).isEqualTo("a");
		}
	}

	@DataProvider
	public Object[][] emptyResults() {
		return new Object[][] {{true}, {false}};
	}

	@Test
	public void nullableRowsRemainDistinctFromAbsentRows() throws SQLException {
		final var query = Query.of("VALUES(CAST(NULL AS VARCHAR(20)))");
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			assertThat(query.as(parser.single(), conn)).isNull();
			assertThat(query.as(parser.singleNull(), conn)).isNull();
			assertThat(query.as(parser.singleOpt(), conn))
				.isEqualTo(Optional.empty());
			assertThat(query.as(parser.list(), conn))
				.isEqualTo(Collections.singletonList(null));
		}
	}

	@Test
	public void orderedCollectionsRetainDuplicatesAndUseFreshContainers()
		throws SQLException
	{
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			final var first = LABELS.as(
				parser.collection(ArrayList::new), conn
			);
			final var second = LABELS.as(
				parser.collection(ArrayList::new), conn
			);
			assertThat(first).isNotSameAs(second);
			assertThat(first).isEqualTo(List.of("b", "a", "b"));
			first.clear();
			assertThat(second).isEqualTo(List.of("b", "a", "b"));
			assertThat(LABELS.as(parser.array(String.class), conn))
				.isEqualTo(new String[]{"b", "a", "b"});
			final var immutable = LABELS.as(parser.unmodifiableList(), conn);
			assertThat(immutable).isEqualTo(List.of("b", "a", "b"));
			assertThatExceptionOfType(UnsupportedOperationException.class)
				.isThrownBy(() -> immutable.add("c"));
			final var orderedSet = LABELS.as(
				parser.collection(LinkedHashSet::new), conn
			);
			assertThat(new ArrayList<>(orderedSet))
				.isEqualTo(List.of("b", "a"));
		}
	}

	@Test
	public void setParsersDeduplicateAndRespectMutability()
		throws SQLException
	{
		final var parser = RowParser.string(1);
		try (var conn = connection()) {
			final var mutable = LABELS.as(parser.set(), conn);
			assertThat(mutable).isEqualTo(Set.of("a", "b"));
			assertThat(mutable.add("c")).isTrue();
			final var immutable = LABELS.as(parser.unmodifiableSet(), conn);
			assertThat(immutable).isEqualTo(Set.of("a", "b"));
			assertThatExceptionOfType(UnsupportedOperationException.class)
				.isThrownBy(() -> immutable.add("c"));
		}
	}

	@Test
	public void defaultRecordParserIsSharedAcrossQueriesAndIsolatedFromOverrides(

	) throws SQLException {
		final var parser = RowParser.record(Person.class);
		final var renamed = Records.parserWithColumnNames(
			Person.class, Map.of("name", "alias")
		);
		final var custom = Records.parserWithFields(
			Person.class,
			Map.of("name", RowParser.string("alias").map(name -> name + "!"))
		);
		final var query = Query.of("""
			SELECT 'eight' AS name, 'other' AS alias, 8 AS id FROM (VALUES(0))
			""");

		try (var conn = connection()) {
			assertThat(PERSON.as(parser.single(), conn))
				.isEqualTo(new Person(7, "seven"));
			assertThat(query.as(renamed.single(), conn))
				.isEqualTo(new Person(8, "other"));
			assertThat(query.as(custom.single(), conn))
				.isEqualTo(new Person(8, "other!"));
			assertThat(Records.parser(Person.class)).isSameAs(parser);
			assertThat(query.as(parser.single(), conn))
				.isEqualTo(new Person(8, "eight"));
		}
	}

	@Test
	public void compositionAndStoredParsersPreserveFieldOrder()
		throws SQLException
	{
		final var binary = RowParser.compose(
			Person::new, RowParser.int32("id"), RowParser.string("name")
		);
		final var fields = RowParser.compose(
			values -> new Person((Integer)values[0], (String)values[1]),
			RowParser.int32("id"),
			RowParser.string("name")
		);
		try (var conn = connection()) {
			final var expected = new Person(7, "seven");
			assertThat(PERSON.as(binary.single(), conn)).isEqualTo(expected);
			assertThat(PERSON.as(fields.single(), conn)).isEqualTo(expected);
			assertThat(PERSON.as(RowParser.record(Person.class).single(), conn))
				.isEqualTo(expected);
			assertThat(PERSON.as(binary.stored("id").single(), conn))
				.isEqualTo(new Stored<>(7L, expected));
		}
	}

	@Test
	public void connectionAwareMappingAndFlatMappingShareContext()
		throws SQLException
	{
		try (var conn = connection()) {
			final var parser = RowParser.int32("id")
				.map((id, context) -> {
					assertThat(context).isSameAs(conn);
					return id;
				})
				.flatMap(id -> RowParser.string("name")
					.map(name -> new Person(id, name)));
			assertThat(PERSON.as(parser.single(), conn))
				.isEqualTo(new Person(7, "seven"));
		}
	}

	@Test
	public void failedSourceSkipsAllMappingCallbacks() throws SQLException {
		final var failure = new SQLException("Source failed");
		final var calls = new AtomicInteger();
		final RowParser<String> source = (_, _) -> { throw failure; };
		final List<RowParser<?>> parsers = List.of(
			source.map(value -> {
				calls.incrementAndGet();
				return value;
			}),
			source.map((value, _) -> {
				calls.incrementAndGet();
				return value;
			}),
			source.flatMap(_ -> {
				calls.incrementAndGet();
				return RowParser.string(1);
			})
		);
		try (var conn = connection()) {
			for (var parser : parsers) {
				assertThatThrownBy(() -> PERSON.as(parser.single(), conn))
					.isSameAs(failure);
			}
		}
		assertThat(calls.get()).isEqualTo(0);
	}

	@Test
	public void mapperFailureIsPropagatedUnchanged() throws SQLException {
		final var failure = new SQLException("Mapper failed");
		final var parser = RowParser.int32("id").map(_ -> { throw failure; });
		try (var conn = connection()) {
			assertThatThrownBy(() -> PERSON.as(parser.single(), conn))
				.isSameAs(failure);
		}
	}

	@Test(dataProvider = "emptyResults")
	public void temporalConversionsPreserveNulls(final boolean nulls)
		throws SQLException
	{
		final var date = nulls ? null : LocalDate.of(2024, 1, 2);
		final var stamp = nulls
			? null
			: Timestamp.valueOf("2024-01-02 03:04:05.123456");
		final var query = Query.of("""
			SELECT CAST(:date AS DATE) AS d, CAST(:stamp AS TIMESTAMP(6)) AS t
			FROM (VALUES(0))
			""").on(Param.value("date", date), Param.value("stamp", stamp));
		try (var conn = connection()) {
			assertThat(query.as(RowParser.date("d").single(), conn))
				.isEqualTo(date);
			assertThat(query.as(RowParser.date(1).single(), conn))
				.isEqualTo(date);
			assertThat(query.as(RowParser.timestamp("t").single(), conn))
				.isEqualTo(stamp);
			assertThat(query.as(RowParser.timestamp(2).single(), conn))
				.isEqualTo(stamp);
			assertThat(query.as(RowParser.instant("t").single(), conn))
				.isEqualTo(nulls ? null : stamp.toInstant());
			assertThat(query.as(RowParser.instant(2).single(), conn))
				.isEqualTo(nulls ? null : stamp.toInstant());
		}
	}

	@Test
	public void ofColumnsAndCsvHandleNullsAndQuotedText() throws SQLException {
		try (var conn = connection()) {
			final var nullable = Query.of(
				"VALUES(7, CAST(NULL AS VARCHAR(20)))"
			);
			assertThat(
				nullable.as(RowParser.ofColumns(Arrays::asList).single(), conn)
			).isEqualTo(Arrays.asList(7, null));
			final var query = Query.of("VALUES(7, CAST(:name AS VARCHAR(100)))")
				.on(Param.value("name", "a,\"quoted\"\r\nline"));
			assertThat(query.as(RowParser.csvLine().single(), conn))
				.isEqualTo("\"7\",\"a,\"\"quoted\"\"\r\nline\"");
		}
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(
			"jdbc:hsqldb:mem:" + UUID.randomUUID() + ";shutdown=true", "SA", ""
		);
	}

}
