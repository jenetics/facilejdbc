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

import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

import io.jenetics.facilejdbc.Transactional;
import io.jenetics.facilejdbc.UncheckedSQLException;
import io.jenetics.jpx.GPX;

/**
 * Stores a complete JPX document in the PostgreSQL or HSQLDB GPX schema. Each operation
 * owns its transaction and uses one connection for the entire object graph.
 */
public record GpxRepository(Transactional database) {

	public GpxRepository {
		Objects.requireNonNull(database);
	}

	public long insert(final GPX gpx) throws SQLException {
		Objects.requireNonNull(gpx);
		try (var tx = database.open()) {
			final var dialect = GpxDialect.of(tx.connection());
			final long id = tx.call(() -> DocumentAccess.insert(dialect, gpx));
			tx.commit();
			return id;
		} catch (UncheckedSQLException error) {
			throw new SQLException(error.getMessage(), error);
		}
	}

	public Optional<GPX> findById(final long id) throws SQLException {
		try (var tx = database.open()) {
			return tx.call(() -> DocumentAccess.findById(id));
		}
	}

}
