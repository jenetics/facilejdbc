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
package io.jenetics.facilejdbc.testdb.gpx;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static io.jenetics.facilejdbc.Param.value;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.facilejdbc.Stored;
import io.jenetics.facilejdbc.Transactional;
import io.jenetics.facilejdbc.util.Queries;
import io.jenetics.jpx.GPX;
import io.jenetics.jpx.Link;
import io.jenetics.jpx.Route;

public class GpxRepositoryTest {

	private final List<Database> databases = new ArrayList<>();
	private Connection hsqldbAnchor;

	private record Database(String name, Transactional source) {
		@Override
		public String toString() {
			return name;
		}
	}

	@BeforeClass
	public void setup() throws IOException, SQLException {
		final String hsqldbUrl = "jdbc:hsqldb:mem:gpx_" + UUID.randomUUID() +
			";shutdown=true";
		final Transactional hsqldb = () -> DriverManager.getConnection(
			hsqldbUrl, "SA", ""
		);
		hsqldbAnchor = hsqldb.connection();
		try (
			var sql = requireNonNull(
				getClass().getResourceAsStream("/gpx-hsqldb.sql")
			)
		) {
			for (var query : Queries.read(sql)) {
				query.execute(hsqldbAnchor);
			}
		}
		databases.add(new Database("HSQLDB", hsqldb));

		final String postgresUrl = System.getenv("GPX_TEST_JDBC_URL");
		if (postgresUrl != null && !postgresUrl.isBlank()) {
			final Transactional postgres = () -> DriverManager.getConnection(
				postgresUrl
			);
			// The PostgreSQL schema script owns its DDL transaction.
			try (
				var sql = requireNonNull(
					getClass().getResourceAsStream("/gpx-psql.sql")
				);
				var connection = postgres.connection();
				var statement = connection.createStatement()
			) {
				statement.execute(new String(sql.readAllBytes(), UTF_8));
			}
			databases.add(new Database("PostgreSQL", postgres));
		}
	}

	@AfterClass(alwaysRun = true)
	public void closeHsqldb() throws SQLException {
		if (hsqldbAnchor != null) {
			hsqldbAnchor.close();
		}
	}

	@Test(dataProvider = "documents")
	public void roundTrip(
		final Database database,
		final GPX.Version version,
		final String xml
	) throws IOException, SQLException {
		final var repository = new GpxRepository(database.source());
		final GPX expected = GPX.Reader.of(version, GPX.Reader.Mode.STRICT)
			.read(new ByteArrayInputStream(xml.getBytes(UTF_8)));

		final String name = "Tour " + version.getValue() + ".gpx";
		final Instant time = Instant.parse("2026-03-04T05:06:07.123456Z");
		final Stored<Long, GPX> stored = repository.insert(
			expected, name, time
		);
		assertThat(stored.value()).isEqualTo(expected);
		try (var tx = database.source().open()) {
			final long matches = tx.call(() -> Query.of("""
				SELECT count(*) FROM gpx.document
				WHERE id = :id AND name = :name AND time = :time
				""")
				.on(
					value("id", stored.id()),
					value("name", name),
					value("time", time)
				)
				.as(RowParser.int64(1).single()));
			assertThat(matches).isOne();
		}
		final var found = repository.findById(stored.id()).orElseThrow();
		assertThat(found.id()).isEqualTo(stored.id());
		final GPX actual = found.value();
		assertThat(repository.findByName(name)).containsExactly(stored);

		assertThat(actual.getVersion()).isEqualTo(version.getValue());
		assertThat(actual).isEqualTo(expected);
		assertThat(actual.getWayPoints().getFirst().getTime()).contains(
			version == GPX.Version.V10
				? Instant.parse("2025-01-02T03:04:06Z")
				: Instant.parse("2025-01-02T03:04:06.123456Z")
		);
		if (version == GPX.Version.V10) {
			final var point = actual.getTracks()
				.getFirst()
				.getSegments()
				.getFirst()
				.getPoints()
				.getFirst();
			assertThat(point.getCourse().orElseThrow().doubleValue())
				.isEqualTo(123.5);
			assertThat(point.getSpeed().orElseThrow().doubleValue())
				.isEqualTo(3.75);
		}
		// JPX equality omits extensions. The XML comparison includes every
		// extension that the selected version's writer emits.
		assertThat(GPX.Writer.DEFAULT.toString(actual))
			.isEqualTo(GPX.Writer.DEFAULT.toString(expected));
	}

	@DataProvider
	public Object[][] databases() {
		return databases.stream()
			.map(database -> new Object[]{database})
			.toArray(Object[][]::new);
	}

	@DataProvider
	public Object[][] documents() {
		final var cases = new ArrayList<Object[]>();
		for (var database : databases) {
			for (var document : xmlDocuments()) {
				cases.add(new Object[]{database, document[0], document[1]});
			}
		}
		return cases.toArray(Object[][]::new);
	}

	private static Object[][] xmlDocuments() {
		return new Object[][] {
			{GPX.Version.V10, """
				<gpx version="1.0" creator="GPX 1.0 test"
				     xmlns="http://www.topografix.com/GPX/1/0">
				  <name>Old tour</name><desc>Version 1.0 metadata</desc>
				  <author>Ada</author><email>ada@example.org</email>
				  <url>https://example.org/ada</url><urlname>Author homepage</urlname>
				  <time>2025-01-02T03:04:05.123456Z</time><keywords>tour</keywords>
				  <bounds minlat="47" minlon="15" maxlat="49" maxlon="17"/>
				  <wpt lat="48" lon="16">
				    <ele>200.25</ele><time>2025-01-02T03:04:06Z</time>
				    <name>Start</name><url>https://example.org/start</url><urlname>Start page</urlname>
				  </wpt>
				  <rte><name>Old route</name><url>https://example.org/route</url><number>2</number>
				    <rtept lat="48.2" lon="16.2"/><rtept lat="48.1" lon="16.1"/>
				  </rte>
				  <trk><name>Old track</name><url>https://example.org/track</url>
				    <trkseg>
				      <trkpt lat="48.25" lon="16.25">
				        <ele>230</ele><course>123.5</course><speed>3.75</speed>
				        <time>2025-01-02T03:05:06.654321Z</time>
				      </trkpt>
				    </trkseg>
				  </trk>
				</gpx>
				"""},
			{GPX.Version.V11, GPX_11}
		};
	}

	private static final String GPX_11 = """
				<gpx version="1.1" creator="GPX 1.1 test"
				     xmlns="http://www.topografix.com/GPX/1/1" xmlns:ex="urn:example:gpx">
				  <metadata>
				    <name>New tour</name><desc>Version 1.1 metadata</desc>
				    <author>
				      <name>Ada</name><email id="ada" domain="example.org"/>
				      <link href="https://example.org/ada"><text>Ada</text></link>
				    </author>
				    <copyright author="Ada"><year>2025</year><license>https://example.org/license</license></copyright>
				    <link href="https://example.org/z"><text>First</text><type>text/html</type></link>
				    <link href="https://example.org/a"><text>Second</text></link>
				    <time>2025-01-02T03:04:05.001002Z</time><keywords>tour, gps</keywords>
				    <bounds minlat="47" minlon="15" maxlat="49" maxlon="17"/>
				    <extensions><ex:note>metadata</ex:note></extensions>
				  </metadata>
				  <wpt lat="48" lon="16">
				    <ele>230.75</ele><time>2025-01-02T05:04:06.123456+02:00</time>
				    <magvar>2.5</magvar><geoidheight>32</geoidheight>
				    <name>Start</name><cmt>Beginning</cmt><desc>Starting point</desc><src>GPS</src>
				    <link href="https://example.org/point"/>
				    <link href="https://example.org/point"/>
				    <sym>Flag</sym><type>Rest area</type><fix>3d</fix><sat>8</sat>
				    <hdop>1.25</hdop><vdop>2.5</vdop><pdop>3.75</pdop>
				    <ageofdgpsdata>2</ageofdgpsdata><dgpsid>100</dgpsid>
				    <extensions><ex:note>point</ex:note></extensions>
				  </wpt>
				  <wpt lat="48" lon="16"><name>Second point</name></wpt>
				  <rte><name>Route B</name><cmt>Planned</cmt><desc>Via the lake</desc><src>Map</src>
				    <link href="https://example.org/route"/><number>17</number><type>Walk</type>
				    <extensions><ex:note>route</ex:note></extensions>
				    <rtept lat="48.2" lon="16.2"/><rtept lat="48.1" lon="16.1"/>
				  </rte>
				  <rte><name>Route A</name></rte>
				  <trk><name>Track B</name><cmt>Recorded</cmt><desc>Actual walk</desc><src>GPS</src>
				    <link href="https://example.org/track"/><number>42</number><type>Walk</type>
				    <extensions><ex:note>track</ex:note></extensions>
				    <trkseg>
				      <trkpt lat="48.3" lon="16.3"/><trkpt lat="48.3" lon="16.3"/>
				      <extensions><ex:note>segment</ex:note></extensions>
				    </trkseg>
				    <trkseg/>
				    <trkseg><trkpt lat="48.1" lon="16.1"/></trkseg>
				  </trk>
				  <trk><name>Track A</name></trk>
				  <extensions><ex:note>document</ex:note></extensions>
				</gpx>
				""";

	@Test(dataProvider = "databases")
	public void findByName(final Database database) throws SQLException {
		final var repository = new GpxRepository(database.source());
		final var first = GPX.builder("first").build();
		final var second = GPX.builder("second").build();
		final var third = GPX.builder("third").build();
		final var storedFirst = repository.insert(first, "Trail_1!%.gpx", null);
		final var storedSecond = repository.insert(
			second, "Trail_12!%.gpx", null
		);
		final var storedThird = repository.insert(third, "Trail_1!%.gpx", null);
		repository.insert(
			GPX.builder("decoy").build(), "TrailX1!extra.gpx", null
		);

		assertThat(repository.findByName("Trail_?!%.gpx"))
			.containsExactly(storedFirst, storedThird);
		assertThat(repository.findByName("Trail_1*!%.gpx"))
			.containsExactly(storedFirst, storedSecond, storedThird);
		assertThat(repository.findByName("Trail_12!%.gpx"))
			.containsExactly(storedSecond);
		assertThat(repository.findByName("Trail_1")).isEmpty();
	}

	@Test(dataProvider = "databases")
	public void findByTimeAndRange(final Database database)
		throws SQLException
	{
		final var repository = new GpxRepository(database.source());
		final var start = Instant.parse("2024-06-07T12:34:56.123456Z");
		final var middle = start.plusSeconds(1);
		final var end = middle.plusSeconds(1);
		final var first = GPX.builder("first").build();
		final var second = GPX.builder("second").build();
		final var third = GPX.builder("third").build();
		final var storedSecond = repository.insert(second, null, middle);
		final var storedFirst = repository.insert(first, null, start);
		final var storedThird = repository.insert(third, null, middle);
		repository.insert(GPX.builder("end").build(), null, end);

		assertThat(repository.findByTime(middle))
			.containsExactly(storedSecond, storedThird);
		assertThat(repository.findByTime(start.plusNanos(1000))).isEmpty();
		assertThat(repository.findByTimeRange(start, end))
			.containsExactly(storedFirst, storedSecond, storedThird);
		assertThat(repository.findByTimeRange(middle, end))
			.containsExactly(storedSecond, storedThird);
		assertThat(repository.findByTimeRange(start, start)).isEmpty();
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> repository.findByTimeRange(end, start));
	}

	@Test(dataProvider = "databases")
	public void deleteByIdCascadesToAllDependentRows(final Database database)
		throws IOException, SQLException
	{
		final var repository = new GpxRepository(database.source());
		final GPX document = GPX.Reader.DEFAULT
			.read(new ByteArrayInputStream(GPX_11.getBytes(UTF_8)));
		final var retained = repository.insert(document);
		final var before = rowCounts(database);
		final var target = repository.insert(document);
		final var inserted = rowCounts(database);
		before.forEach((table, count) ->
			assertThat(inserted.get(table)).as(table).isGreaterThan(count));

		assertThat(repository.deleteById(target.id())).isTrue();
		assertThat(repository.findById(target.id())).isEmpty();
		assertThat(rowCounts(database)).isEqualTo(before);
		assertThat(repository.deleteById(target.id())).isFalse();
		assertThat(repository.findById(retained.id())).contains(retained);
	}

	private static Map<String, Long> rowCounts(final Database database)
		throws SQLException
	{
		final var counts = new LinkedHashMap<String, Long>();
		try (var tx = database.source().open()) {
			tx.run(() -> {
				for (var table : List.of(
					"document", "metadata", "person", "copyright", "bounds",
					"route", "track", "track_segment", "way_point", "link"
				)) {
					final long count = Query.of(
						"SELECT count(*) FROM gpx." + table
					).as(RowParser.int64(1).single());
					counts.put(table, count);
				}
			});
		}
		return counts;
	}

	@Test(dataProvider = "databases")
	public void missingDocumentAndEmptyCollections(final Database database)
		throws SQLException
	{
		final var repository = new GpxRepository(database.source());
		assertThat(repository.findById(-1)).isEmpty();
		final GPX empty = GPX.builder(GPX.Version.V11, "Empty document")
			.build();
		final var stored = repository.insert(empty);
		assertThat(stored.value()).isEqualTo(empty);
		assertThat(repository.findById(stored.id())).contains(stored);
	}

	@Test(dataProvider = "databases")
	public void rollsBackWhenAChildInsertFails(final Database database)
		throws SQLException
	{
		final var repository = new GpxRepository(database.source());
		final String creator = UUID.randomUUID().toString();
		final GPX gpx = GPX.builder(GPX.Version.V11, creator).addRoute(
			Route.builder()
				.addLink(Link.of("https://example.org/rejected"))
				.build()
		).build();

		// Reject the link after the document and route rows have been inserted.
		try (var connection = database.source().connection();
			var statement = connection.createStatement())
		{
			statement.execute("""
				ALTER TABLE gpx.link ADD CONSTRAINT gpx_test_link
				CHECK (href <> 'https://example.org/rejected')
				""");
			try {
				final var error = catchThrowableOfType(
					SQLException.class, () -> repository.insert(gpx)
				);
				assertThat(error.getSQLState()).startsWith("23");
				assertThat(error.getMessage())
					.containsIgnoringCase("gpx_test_link");
			} finally {
				statement.execute(
					"ALTER TABLE gpx.link DROP CONSTRAINT gpx_test_link"
				);
			}
		}

		try (var tx = database.source().open()) {
			final long documents = tx.call(() -> Query.of("""
				SELECT count(*) FROM gpx.document WHERE creator = :creator
				""")
				.on(value("creator", creator))
				.as(RowParser.int64(1).single()));
			assertThat(documents).isZero();
		}
	}

}
