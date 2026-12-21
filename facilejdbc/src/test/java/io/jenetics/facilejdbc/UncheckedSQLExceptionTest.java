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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;

import org.testng.Assert;
import org.testng.annotations.Test;

public class UncheckedSQLExceptionTest {

	@Test
	public void constructorsPreserveTypedCauseAndExplicitMessage() {
		final var cause = new SQLTimeoutException("Database timeout", "HYT00", 7);
		final var explicit = new UncheckedSQLException("Reading results failed", cause);
		Assert.assertEquals(explicit.getMessage(), "Reading results failed");
		Assert.assertSame(explicit.getCause(), cause);
		Assert.assertSame(new UncheckedSQLException(cause).getCause(), cause);
		final var withoutMessage = new UncheckedSQLException(null, cause);
		Assert.assertNull(withoutMessage.getMessage());
		Assert.assertSame(withoutMessage.getCause(), cause);
	}

	@Test
	public void constructorsRejectMissingCause() {
		Assert.expectThrows(NullPointerException.class,
			() -> new UncheckedSQLException((SQLException)null));
		Assert.expectThrows(NullPointerException.class,
			() -> new UncheckedSQLException("message", null));
	}

	@Test
	public void serializationRetainsSqlDetailsChainAndSuppressedFailures() throws Exception {
		final var cause = new SQLTimeoutException("Database timeout", "HYT00", 7);
		cause.setNextException(new SQLException("Additional detail", "42000", 8));
		final var original = new UncheckedSQLException("Reading results failed", cause);
		original.addSuppressed(new IOException("Result cleanup failed"));
		final var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes)) {
			out.writeObject(original);
		}
		final UncheckedSQLException restored;
		try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			restored = (UncheckedSQLException)in.readObject();
		}
		Assert.assertNotSame(restored, original);
		Assert.assertEquals(restored.getMessage(), original.getMessage());
		Assert.assertTrue(restored.getCause() instanceof SQLTimeoutException);
		Assert.assertEquals(restored.getCause().getMessage(), "Database timeout");
		Assert.assertEquals(restored.getCause().getSQLState(), "HYT00");
		Assert.assertEquals(restored.getCause().getErrorCode(), 7);
		final var next = restored.getCause().getNextException();
		Assert.assertEquals(next.getMessage(), "Additional detail");
		Assert.assertEquals(next.getSQLState(), "42000");
		Assert.assertEquals(next.getErrorCode(), 8);
		Assert.assertEquals(restored.getSuppressed().length, 1);
		Assert.assertTrue(restored.getSuppressed()[0] instanceof IOException);
		Assert.assertEquals(restored.getSuppressed()[0].getMessage(), "Result cleanup failed");
	}

	@Test
	public void deserializationRejectsNonSqlCause() throws IOException {
		final var cause = new SQLException("Original SQL cause");
		final var original = new UncheckedSQLException("message", cause);
		final var bytes = new ByteArrayOutputStream();
		try (var out = new ObjectOutputStream(bytes) {
			{ enableReplaceObject(true); }
			@Override protected Object replaceObject(final Object value) {
				return value == cause ? new IOException("Invalid replacement cause") : value;
			}
		}) {
			out.writeObject(original);
		}
		try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			Assert.expectThrows(InvalidObjectException.class, in::readObject);
		}
	}

}
