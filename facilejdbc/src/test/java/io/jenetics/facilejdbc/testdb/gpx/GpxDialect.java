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

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;

import io.jenetics.facilejdbc.Query;

enum GpxDialect {
	HSQLDB,
	POSTGRESQL;

	static GpxDialect of(final Connection connection) throws SQLException {
		final String product = connection.getMetaData().getDatabaseProductName();
		return switch (product) {
			case "HSQL Database Engine" -> HSQLDB;
			case "PostgreSQL" -> POSTGRESQL;
			default -> throw new SQLFeatureNotSupportedException("Unsupported GPX database: " + product);
		};
	}

	// The schemas differ only in how they accept an extension parameter.
	record Insert(Query hsqldb, Query postgresql) {

		Insert(final String sql) {
			this(
				Query.of(sql),
				Query.of(sql.replace(":extensions", "CAST(:extensions AS xml)"))
			);
		}

		Query query(final GpxDialect dialect) {
			return switch (dialect) {
				case HSQLDB -> hsqldb;
				case POSTGRESQL -> postgresql;
			};
		}

	}

}
