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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.Metadata;

final class MetadataAccess {

	private MetadataAccess() {
	}

	private static final Dctor<Metadata> DCTOR = Dctor.of(
		field("name", metadata -> metadata.getName().orElse(null)),
		field("description", metadata -> metadata.getDescription().orElse(null)),
		field("time", metadata -> metadata.getTime().map(time -> time.atOffset(ZoneOffset.UTC)).orElse(null)),
		field("keywords", metadata -> metadata.getKeywords().orElse(null)),
		field("extensions", metadata -> XmlExtensions.encode(metadata.getExtensions().orElse(null)))
	);

	private static final RowParser<Metadata> PARSER = (row, _) -> {
		final long id = row.getLong("document_id");
		final var time = row.getObject("time", OffsetDateTime.class);
		return Metadata.of(
			row.getString("name"), row.getString("description"), PersonAccess.select(id),
			CopyrightAccess.select(id), LinkAccess.select(LinkAccess.Owner.METADATA, id),
			time == null ? null : time.toInstant(), row.getString("keywords"),
			BoundsAccess.select(id), XmlExtensions.decode(row.getString("extensions"))
		);
	};

	private static final Query INSERT = Query.of("""
		INSERT INTO gpx.metadata(document_id, name, description, time, keywords, extensions)
		VALUES (:document_id, :name, :description, :time, :keywords, CAST(:extensions AS xml))
		""");
	private static final Query SELECT = Query.of("""
		SELECT document_id, name, description, time, keywords, extensions
		FROM gpx.metadata WHERE document_id = :id
		""");

	static void insert(final long id, final Metadata metadata) throws SQLException {
		INSERT.on(value("document_id", id)).on(metadata, DCTOR).executeUpdate();
		if (metadata.getAuthor().isPresent()) {
			PersonAccess.insert(id, metadata.getAuthor().orElseThrow());
		}
		if (metadata.getCopyright().isPresent()) {
			CopyrightAccess.insert(id, metadata.getCopyright().orElseThrow());
		}
		if (metadata.getBounds().isPresent()) {
			BoundsAccess.insert(id, metadata.getBounds().orElseThrow());
		}
		LinkAccess.insert(LinkAccess.Owner.METADATA, id, metadata.getLinks());
	}

	static Metadata select(final long id) throws SQLException {
		return SELECT.on(value("id", id)).as(PARSER.singleNull());
	}

}
