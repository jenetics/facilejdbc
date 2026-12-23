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
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.jenetics.facilejdbc.Stored;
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

	public Stored<Long, GPX> insert(final GPX gpx) throws SQLException {
		return insert(gpx, null, null);
	}

	/**
	 * Store the optional document name and timestamp independently of the
	 * name and time embedded in the GPX metadata.
	 */
	public Stored<Long, GPX> insert(final GPX gpx, final String name, final Instant time)
		throws SQLException
	{
		Objects.requireNonNull(gpx);

		try (var tx = database.open()) {
			final long id = tx.call(() -> DocumentAccess.insert(gpx, name, time));
			tx.commit();
			return new Stored<>(id, gpx);
		} catch (UncheckedSQLException error) {
			throw new SQLException(error.getMessage(), error);
		}
	}

	/**
	 * Delete the document and its dependent rows.
	 *
	 * @return true if the document existed
	 */
	public boolean deleteById(final long id) throws SQLException {
		try (var tx = database.open()) {
			final boolean deleted = tx.call(() -> DocumentAccess.deleteById(id));
			tx.commit();
			return deleted;
		}
	}

	public Optional<Stored<Long, GPX>> findById(final long id) throws SQLException {
		try (var tx = database.open()) {
			return tx.call(() -> DocumentAccess.findById(id));
		}
	}

	/**
	 * Match the complete document name in ID order. A star matches zero or
	 * more characters, a question mark matches one, and all other characters
	 * are literal.
	 */
	public List<Stored<Long, GPX>> findByName(final String glob) throws SQLException {
		try (var tx = database.open()) {
			return tx.call(() -> DocumentAccess.findByName(glob));
		}
	}

	/** Find documents with the given stored timestamp in ID order. */
	public List<Stored<Long, GPX>> findByTime(final Instant time) throws SQLException {
		try (var tx = database.open()) {
			return tx.call(() -> DocumentAccess.findByTime(time));
		}
	}

	/**
	 * Find documents from the inclusive start to the exclusive end, ordered
	 * by document time and then ID.
	 *
	 * @throws IllegalArgumentException if {@code from} is after {@code to}
	 */
	public List<Stored<Long, GPX>> findByTimeRange(final Instant from, final Instant to)
		throws SQLException
	{
		try (var tx = database.open()) {
			return tx.call(() -> DocumentAccess.findByTimeRange(from, to));
		}
	}

}
