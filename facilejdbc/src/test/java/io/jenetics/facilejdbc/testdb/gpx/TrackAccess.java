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
import static io.jenetics.facilejdbc.RowParser.int64;

import java.sql.SQLException;
import java.util.List;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.Track;
import io.jenetics.jpx.UInt;

final class TrackAccess {

	private TrackAccess() {
	}

	private static final Dctor<Track> DCTOR = Dctor.of(
		field("name", track -> track.getName().orElse(null)),
		field("comment", track -> track.getComment().orElse(null)),
		field("description", track -> track.getDescription().orElse(null)),
		field("source", track -> track.getSource().orElse(null)),
		field("number", track -> track.getNumber().map(UInt::intValue).orElse(null)),
		field("type", track -> track.getType().orElse(null)),
		field("extensions", track -> XmlExtensions.encode(track.getExtensions().orElse(null)))
	);

	private static final RowParser<Track> PARSER = (row, _) -> {
		final long id = row.getLong("id");
		final var number = row.getObject("number", Integer.class);
		return Track.of(
			row.getString("name"), row.getString("comment"), row.getString("description"),
			row.getString("source"), LinkAccess.select(LinkAccess.Owner.TRACK, id),
			number == null ? null : UInt.of(number), row.getString("type"),
			XmlExtensions.decode(row.getString("extensions")),
			TrackSegmentAccess.select(id)
		);
	};

	private static final Query INSERT = Query.of("""
		INSERT INTO gpx.track(document_id, position, name, comment, description, source, number, type, extensions)
		VALUES (:document_id, :position, :name, :comment, :description, :source, :number, :type, CAST(:extensions AS xml))
		RETURNING id
		""");
	private static final Query SELECT = Query.of("""
		SELECT id, name, comment, description, source, number, type, extensions
		FROM gpx.track WHERE document_id = :id ORDER BY position
		""");

	static void insertAll(final long documentId, final List<Track> tracks) throws SQLException {
		final var query = INSERT.on(value("document_id", documentId));
		int position = 0;
		for (var track : tracks) {
			final long id = query.on(value("position", position++))
				.on(track, DCTOR).as(int64("id").single());
			LinkAccess.insert(LinkAccess.Owner.TRACK, id, track.getLinks());
			TrackSegmentAccess.insertAll(id, track.getSegments());
		}
	}

	static List<Track> select(final long id) throws SQLException {
		return SELECT.on(value("id", id)).as(PARSER.list());
	}

}
