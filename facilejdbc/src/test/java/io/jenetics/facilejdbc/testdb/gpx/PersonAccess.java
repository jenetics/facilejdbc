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
import io.jenetics.jpx.Email;
import io.jenetics.jpx.Person;

final class PersonAccess {

	private PersonAccess() {
	}

	private static final Dctor<Person>
		DCTOR =
		Dctor.of(
			field("name", Person::getName),
			field("email_id", p -> p.getEmail().map(Email::getID)),
			field("email_domain", p -> p.getEmail().map(Email::getDomain))
		);

	private static final RowParser<Person>
		PARSER =
		(row, _) -> {
			final var emailId = row.getString("email_id");

			return Person.of(
				row.getString("name"),
				emailId == null
					? null
					: Email.of(emailId, row.getString("email_domain")),
				LinkAccess.select(LinkAccess.Owner.PERSON, row.getLong("metadata_id"))
					.stream()
					.findFirst()
					.orElse(null)
			);
		};

	private static final Query
		INSERT =
		Query.of("""
			INSERT INTO gpx.person(metadata_id, name, email_id, email_domain)
			VALUES (:metadata_id, :name, :email_id, :email_domain)
			"""
		);

	private static final Query
		SELECT =
		Query.of("""
			SELECT metadata_id, name, email_id, email_domain
			FROM gpx.person
			WHERE metadata_id = :id
			"""
		);

	static void insert(final long id, final Person person) throws SQLException {
		INSERT
			.on(value("metadata_id", id))
			.on(person, DCTOR)
			.executeUpdate();

		if (person.getLink().isPresent()) {
			LinkAccess.insert(
				LinkAccess.Owner.PERSON,
				id,
				List.of(person.getLink().orElseThrow())
			);
		}
	}

	static Person select(final long id) throws SQLException {
		return SELECT
			.on(value("id", id))
			.as(PARSER.singleNull());
	}

}
