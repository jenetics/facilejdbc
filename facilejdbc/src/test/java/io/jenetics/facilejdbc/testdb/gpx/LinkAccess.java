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
import io.jenetics.jpx.Link;

final class LinkAccess {

	private LinkAccess() {
	}

	private static final Dctor<Link>
		DCTOR =
		Dctor.of(
			field("href", link -> link.getHref().toString()),
			field("text", Link::getText),
			field("type", Link::getType)
		);

	private static final RowParser<Link>
		PARSER =
		(row, _) -> Link.of(
			row.getString("href"),
			row.getString("text"),
			row.getString("type")
		);

	enum Owner {
		METADATA("metadata_id"),
		PERSON("person_id"),
		ROUTE("route_id"),
		TRACK("track_id"),
		WAY_POINT("way_point_id");

		private final Query insert;
		private final Query select;

		Owner(final String column) {
			insert = Query.of("""
				INSERT INTO gpx.link(%s, position, href, text, type)
				VALUES (:id, :position, :href, :text, :type)
				""".formatted(column)
			);
			select = Query.of("""
				SELECT href, text, type FROM gpx.link
				WHERE %s = :id ORDER BY position
				""".formatted(column)
			);
		}

	}

	static void insert(final Owner owner, final long id, final List<Link> links)
		throws SQLException
	{
		final var query = owner.insert.on(value("id", id));
		int position = 0;
		for (var link : links) {
			query
				.on(value("position", position++))
				.on(link, DCTOR)
				.executeUpdate();
		}
	}

	static List<Link> select(final Owner owner, final long id) throws SQLException {
		return owner.select
			.on(value("id", id))
			.as(PARSER.list());
	}

}
