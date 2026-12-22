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
import java.util.List;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.TrackSegment;

final class TrackSegmentAccess {

	private TrackSegmentAccess() {
	}

	private static final Dctor<TrackSegment> DCTOR = Dctor.of(
		field("extensions", TrackSegment::getExtensions, extensions -> extensions.map(XmlExtensions::encode))
	);

	private static final RowParser<TrackSegment> PARSER = (row, _) -> TrackSegment.of(
		WayPointAccess.select(WayPointAccess.Owner.SEGMENT, row.getLong("id")),
		XmlExtensions.decode(row.getString("extensions"))
	);

	private static final GpxDialect.Insert INSERT = new GpxDialect.Insert("""
		INSERT INTO gpx.track_segment(track_id, position, extensions)
		VALUES (:track_id, :position, :extensions)
		""");
	private static final Query SELECT = Query.of("""
		SELECT id, extensions FROM gpx.track_segment
		WHERE track_id = :id ORDER BY position
		""");

	static void insertAll(
		final GpxDialect dialect,
		final long trackId,
		final List<TrackSegment> segments
	) throws SQLException {
		final var query = INSERT.query(dialect).on(value("track_id", trackId));
		int position = 0;
		for (var segment : segments) {
			final long id = query.on(value("position", position++))
				.on(segment, DCTOR).executeInsert().orElseThrow();
			WayPointAccess.insert(dialect, WayPointAccess.Owner.SEGMENT, id, segment.getPoints());
		}
	}

	static List<TrackSegment> select(final long id) throws SQLException {
		return SELECT.on(value("id", id)).as(PARSER.list());
	}

}
