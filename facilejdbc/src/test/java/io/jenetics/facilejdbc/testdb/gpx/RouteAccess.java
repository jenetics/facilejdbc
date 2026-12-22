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
import io.jenetics.jpx.Route;
import io.jenetics.jpx.UInt;

final class RouteAccess {

	private RouteAccess() {
	}

	private static final Dctor<Route> DCTOR = Dctor.of(
		field("name", route -> route.getName().orElse(null)),
		field("comment", route -> route.getComment().orElse(null)),
		field("description", route -> route.getDescription().orElse(null)),
		field("source", route -> route.getSource().orElse(null)),
		field("number", route -> route.getNumber().map(UInt::intValue).orElse(null)),
		field("type", route -> route.getType().orElse(null)),
		field("extensions", route -> XmlExtensions.encode(route.getExtensions().orElse(null)))
	);

	private static final RowParser<Route> PARSER = (row, _) -> {
		final long id = row.getLong("id");
		final var number = row.getObject("number", Integer.class);
		return Route.of(
			row.getString("name"), row.getString("comment"), row.getString("description"),
			row.getString("source"), LinkAccess.select(LinkAccess.Owner.ROUTE, id),
			number == null ? null : UInt.of(number), row.getString("type"),
			XmlExtensions.decode(row.getString("extensions")),
			WayPointAccess.select(WayPointAccess.Owner.ROUTE, id)
		);
	};

	private static final Query INSERT = Query.of("""
		INSERT INTO gpx.route(document_id, position, name, comment, description, source, number, type, extensions)
		VALUES (:document_id, :position, :name, :comment, :description, :source, :number, :type, CAST(:extensions AS xml))
		RETURNING id
		""");
	private static final Query SELECT = Query.of("""
		SELECT id, name, comment, description, source, number, type, extensions
		FROM gpx.route WHERE document_id = :id ORDER BY position
		""");

	static void insertAll(final long documentId, final List<Route> routes) throws SQLException {
		final var query = INSERT.on(value("document_id", documentId));
		int position = 0;
		for (var route : routes) {
			final long id = query.on(value("position", position++))
				.on(route, DCTOR).as(int64("id").single());
			LinkAccess.insert(LinkAccess.Owner.ROUTE, id, route.getLinks());
			WayPointAccess.insert(WayPointAccess.Owner.ROUTE, id, route.getPoints());
		}
	}

	static List<Route> select(final long id) throws SQLException {
		return SELECT.on(value("id", id)).as(PARSER.list());
	}

}
