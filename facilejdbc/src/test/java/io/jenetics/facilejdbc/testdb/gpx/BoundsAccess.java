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

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;

import io.jenetics.jpx.Bounds;

final class BoundsAccess {

	private BoundsAccess() {
	}

	private static final Dctor<Bounds>
		DCTOR =
		Dctor.of(
			field("min_latitude", b -> b.getMinLatitude().doubleValue()),
			field("min_longitude", b -> b.getMinLongitude().doubleValue()),
			field("max_latitude", b -> b.getMaxLatitude().doubleValue()),
			field("max_longitude", b -> b.getMaxLongitude().doubleValue())
		);

	private static final RowParser<Bounds>
		PARSER =
		(row, _) -> Bounds.of(
			row.getDouble("min_latitude"),
			row.getDouble("min_longitude"),
			row.getDouble("max_latitude"),
			row.getDouble("max_longitude")
		);

	private static final Query
		INSERT =
		Query.of("""
			INSERT INTO gpx.bounds(
			    metadata_id,
			    min_latitude,
			    min_longitude,
			    max_latitude,
			    max_longitude
			)
			VALUES (
			    :metadata_id,
			    :min_latitude,
			    :min_longitude,
			    :max_latitude,
			    :max_longitude
			)
			"""
		);

	private static final Query
		SELECT =
		Query.of("""
			SELECT min_latitude, min_longitude, max_latitude, max_longitude
			FROM gpx.bounds
			WHERE metadata_id = :id
			"""
		);

	static void insert(final long id, final Bounds bounds) throws SQLException {
		INSERT
			.on(value("metadata_id", id))
			.on(bounds, DCTOR)
			.executeUpdate();
	}

	static Bounds select(final long id) throws SQLException {
		return SELECT
			.on(value("id", id))
			.as(PARSER.singleNull());
	}

}
