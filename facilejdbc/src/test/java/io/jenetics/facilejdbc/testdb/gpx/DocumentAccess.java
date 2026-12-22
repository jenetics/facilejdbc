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

import static io.jenetics.facilejdbc.Dctor.field;
import static io.jenetics.facilejdbc.Param.value;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.facilejdbc.Stored;
import io.jenetics.jpx.GPX;

final class DocumentAccess {

	private DocumentAccess() {
	}

	private static final Dctor<GPX>
		DCTOR =
		Dctor.of(
			field("version", GPX::getVersion),
			field("creator", GPX::getCreator),
			field("extensions", GPX::getExtensions, e -> e.map(XmlExtensions::encode))
		);

	private static final RowParser<GPX>
		PARSER =
		(row, _) -> {
			final long id = row.getLong("id");

			return GPX.of(
				GPX.Version.of(row.getString("version")),
				row.getString("creator"),
				MetadataAccess.select(id),
				WayPointAccess.select(WayPointAccess.Owner.DOCUMENT, id),
				RouteAccess.select(id),
				TrackAccess.select(id),
				XmlExtensions.decode(row.getString("extensions"))
			);
		};

	private static final Query
		INSERT =
		Query.of("""
			INSERT INTO gpx.document(version, creator, name, time, extensions)
			VALUES (:version, :creator, :name, :time, :extensions)
			"""
		);

	private static final Query
		DELETE_BY_ID =
		Query.of("DELETE FROM gpx.document WHERE id = :id");

	private static final String
		SELECT =
		"""
		SELECT id, version, creator, extensions
		FROM gpx.document
		""";

	private static final Query
		BY_ID =
		Query.of(SELECT + "WHERE id = :id");

	private static final Query
		BY_NAME =
		Query.of(SELECT + """
			WHERE name LIKE :pattern ESCAPE '!'
			ORDER BY id
			"""
		);

	private static final Query
		BY_TIME =
		Query.of(SELECT + """
			WHERE time = :time
			ORDER BY id
			"""
		);

	private static final Query
		BY_TIME_RANGE =
		Query.of(SELECT + """
			WHERE time >= :from AND time < :to
			ORDER BY time, id
			"""
		);

	static long insert(final GPX gpx) throws SQLException {
		return insert(gpx, null, null);
	}

	static long insert(final GPX gpx, final String name, final Instant time)
		throws SQLException
	{
		final long id = INSERT
			.on(gpx, DCTOR)
			.on(value("name", name), value("time", time))
			.executeInsert()
			.orElseThrow();

		if (gpx.getMetadata().isPresent()) {
			MetadataAccess.insert(id, gpx.getMetadata().orElseThrow());
		}
		WayPointAccess.insert(WayPointAccess.Owner.DOCUMENT, id, gpx.getWayPoints());
		RouteAccess.insertAll(id, gpx.getRoutes());
		TrackAccess.insertAll(id, gpx.getTracks());
		return id;
	}

	static boolean deleteById(final long id) throws SQLException {
		return DELETE_BY_ID
			.on(value("id", id))
			.executeUpdate() == 1;
	}

	static Optional<Stored<Long, GPX>> findById(final long id) throws SQLException {
		return BY_ID
			.on(value("id", id))
			.as(PARSER.stored("id").singleOpt());
	}

	static List<Stored<Long, GPX>> findByName(final String glob) throws SQLException {
		final String pattern = glob
			.replace("!", "!!")
			.replace("%", "!%")
			.replace("_", "!_")
			.replace('*', '%')
			.replace('?', '_');

		return BY_NAME
			.on(value("pattern", pattern))
			.as(PARSER.stored("id").list());
	}

	static List<Stored<Long, GPX>> findByTime(final Instant time) throws SQLException {
		return BY_TIME
			.on(value("time", Objects.requireNonNull(time)))
			.as(PARSER.stored("id").list());
	}

	static List<Stored<Long, GPX>> findByTimeRange(final Instant from, final Instant to)
		throws SQLException
	{
		if (from.isAfter(to)) {
			throw new IllegalArgumentException(
				"Start time must precede or equal end time."
			);
		}
		return BY_TIME_RANGE
			.on(value("from", from), value("to", to))
			.as(PARSER.stored("id").list());
	}

}
