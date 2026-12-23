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

import java.net.URI;
import java.sql.SQLException;
import java.time.Year;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.Copyright;

final class CopyrightAccess {

	private CopyrightAccess() {
	}

	private static final Dctor<Copyright>
		DCTOR =
		Dctor.of(
			field("author", Copyright::getAuthor),
			field("year", c -> c.getYear().map(Year::getValue)),
			field("license", c -> c.getLicense().map(URI::toString))
		);

	private static final RowParser<Copyright>
		PARSER =
		(row, _) -> {
			final var year = row.getObject("year", Integer.class);
			final var license = row.getString("license");

			return Copyright.of(
				row.getString("author"),
				year == null ? null : Year.of(year),
				license == null ? null : URI.create(license)
			);
		};

	private static final Query
		INSERT =
		Query.of("""
			INSERT INTO gpx.copyright(metadata_id, author, year, license)
			VALUES (:metadata_id, :author, :year, :license)
			"""
		);

	private static final Query
		SELECT =
		Query.of("""
			SELECT author, year, license
			FROM gpx.copyright
			WHERE metadata_id = :id
			"""
		);

	static void insert(final long id, final Copyright copyright) throws SQLException {
		INSERT
			.on(value("metadata_id", id))
			.on(copyright, DCTOR)
			.executeUpdate();
	}

	static Copyright select(final long id) throws SQLException {
		return SELECT
			.on(value("id", id))
			.as(PARSER.singleNull());
	}

}
