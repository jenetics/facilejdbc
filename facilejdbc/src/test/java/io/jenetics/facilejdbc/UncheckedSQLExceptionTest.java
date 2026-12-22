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
package io.jenetics.facilejdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;

import org.testng.annotations.Test;

public class UncheckedSQLExceptionTest {

	@Test
	public void constructorsPreserveTypedCauseAndExplicitMessage() {
		final var cause = new SQLTimeoutException(
			"Database timeout", "HYT00", 7
		);
		final var explicit = new UncheckedSQLException(
			"Reading results failed", cause
		);
		assertThat(explicit.getMessage()).isEqualTo("Reading results failed");
		assertThat((Throwable)explicit.getCause()).isSameAs(cause);
		assertThat((Throwable)new UncheckedSQLException(cause).getCause())
			.isSameAs(cause);
		final var withoutMessage = new UncheckedSQLException(null, cause);
		assertThat(withoutMessage.getMessage()).isNull();
		assertThat((Throwable)withoutMessage.getCause()).isSameAs(cause);
	}

	@Test
	public void constructorsRejectMissingCause() {
		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> new UncheckedSQLException((SQLException)null));
		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> new UncheckedSQLException("message", null));
	}

	@Test
	public void serializationRetainsSqlDetailsChainAndSuppressedFailures()
		throws Exception
	{
		final var cause = new SQLTimeoutException(
			"Database timeout", "HYT00", 7
		);
		cause.setNextException(
			new SQLException("Additional detail", "42000", 8)
		);
		final var original = new UncheckedSQLException(
			"Reading results failed", cause
		);
		original.addSuppressed(new IOException("Result cleanup failed"));
		final var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes)) {
			out.writeObject(original);
		}
		final UncheckedSQLException restored;
		try (
			var in = new ObjectInputStream(
				new ByteArrayInputStream(bytes.toByteArray())
			)
		) {
			restored = (UncheckedSQLException)in.readObject();
		}
		assertThat(restored).isNotSameAs(original);
		assertThat(restored.getMessage()).isEqualTo(original.getMessage());
		assertThat((Throwable)restored.getCause())
			.isInstanceOf(SQLTimeoutException.class);
		assertThat(restored.getCause().getMessage())
			.isEqualTo("Database timeout");
		assertThat(restored.getCause().getSQLState()).isEqualTo("HYT00");
		assertThat(restored.getCause().getErrorCode()).isEqualTo(7);
		final var next = restored.getCause().getNextException();
		assertThat(next.getMessage()).isEqualTo("Additional detail");
		assertThat(next.getSQLState()).isEqualTo("42000");
		assertThat(next.getErrorCode()).isEqualTo(8);
		assertThat(restored.getSuppressed()).hasSize(1);
		assertThat(restored.getSuppressed()[0]).isInstanceOf(IOException.class);
		assertThat(restored.getSuppressed()[0].getMessage())
			.isEqualTo("Result cleanup failed");
	}

	@Test
	public void deserializationRejectsNonSqlCause() throws IOException {
		final var cause = new SQLException("Original SQL cause");
		final var original = new UncheckedSQLException("message", cause);
		final var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes) {
			{ enableReplaceObject(true); }
			@Override protected Object replaceObject(final Object value) {
				return value == cause
					? new IOException("Invalid replacement cause")
					: value;
			}
		}) {
			out.writeObject(original);
		}
		try (
			var in = new ObjectInputStream(
				new ByteArrayInputStream(bytes.toByteArray())
			)
		) {
			assertThatExceptionOfType(InvalidObjectException.class)
				.isThrownBy(in::readObject);
		}
	}

}
