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
import java.util.Optional;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.GPX;

final class DocumentAccess {

	private DocumentAccess() {
	}

	private static final Dctor<GPX> DCTOR = Dctor.of(
		field("version", GPX::getVersion),
		field("creator", GPX::getCreator),
		field("extensions", GPX::getExtensions, extensions -> extensions.map(XmlExtensions::encode))
	);

	private static final RowParser<GPX> PARSER = (row, _) -> {
		final long id = row.getLong("id");
		return GPX.of(
			GPX.Version.of(row.getString("version")), row.getString("creator"),
			MetadataAccess.select(id), WayPointAccess.select(WayPointAccess.Owner.DOCUMENT, id),
			RouteAccess.select(id), TrackAccess.select(id),
			XmlExtensions.decode(row.getString("extensions"))
		);
	};

	private static final GpxDialect.Insert INSERT = new GpxDialect.Insert("""
		INSERT INTO gpx.document(version, creator, extensions)
		VALUES (:version, :creator, :extensions)
		""");
	private static final Query SELECT = Query.of("""
		SELECT id, version, creator, extensions FROM gpx.document WHERE id = :id
		""");

	static long insert(final GpxDialect dialect, final GPX gpx) throws SQLException {
		final long id = INSERT.query(dialect).on(gpx, DCTOR).executeInsert().orElseThrow();
		if (gpx.getMetadata().isPresent()) {
			MetadataAccess.insert(dialect, id, gpx.getMetadata().orElseThrow());
		}
		WayPointAccess.insert(dialect, WayPointAccess.Owner.DOCUMENT, id, gpx.getWayPoints());
		RouteAccess.insertAll(dialect, id, gpx.getRoutes());
		TrackAccess.insertAll(dialect, id, gpx.getTracks());
		return id;
	}

	static Optional<GPX> findById(final long id) throws SQLException {
		return SELECT.on(value("id", id)).as(PARSER.singleOpt());
	}

}
