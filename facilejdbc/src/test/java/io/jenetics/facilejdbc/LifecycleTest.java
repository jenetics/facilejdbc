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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

public class LifecycleTest {

	@Test
	public void closeableSnapshotsActionsAndClosesInReverseOrder() throws IOException {
		final List<String> order = new ArrayList<>();
		final List<Lifecycle.ThrowingRunnable<IOException>> actions = new ArrayList<>();
		actions.add(() -> order.add("first"));
		actions.add(() -> order.add("second"));
		final var closeable = Lifecycle.ExtendedCloseable.of(actions);
		actions.add(() -> order.add("not owned"));
		closeable.close();
		Assert.assertEquals(order, List.of("second", "first"));
	}

	@Test(dataProvider = "primaryFailures")
	public void cleanupContinuesAndPreservesPrimaryFailure(final Throwable failure) {
		final List<String> order = new ArrayList<>();
		final var secondary = new IOException("Secondary cleanup failure");
		final Lifecycle.ExtendedCloseable<IOException> closeable = Lifecycle.ExtendedCloseable.of(
			() -> order.add("last"),
			() -> { order.add("second"); throw secondary; },
			() -> { order.add("first"); fail(failure); }
		);
		final var thrown = Assert.expectThrows(failure.getClass(), closeable::close);
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(order, List.of("first", "second", "last"));
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{secondary});
	}

	@DataProvider
	public Object[][] primaryFailures() {
		return new Object[][] {
			{new IOException("Checked failure")},
			{new IllegalStateException("Runtime failure")},
			{new AssertionError("Assertion failure")}
		};
	}

	@Test
	public void repeatedPrimaryFailureDoesNotInterruptCleanup() {
		final var primary = new IOException("Shared failure");
		final var secondary = new IOException("Later failure");
		final Lifecycle.ExtendedCloseable<IOException> closeable = Lifecycle.ExtendedCloseable.of(
			() -> { throw secondary; },
			() -> { throw primary; },
			() -> { throw primary; }
		);
		Assert.assertSame(Assert.expectThrows(IOException.class, closeable::close), primary);
		Assert.assertEquals(primary.getSuppressed(), new Throwable[]{secondary});
	}

	@Test
	public void allResourcesAreAttemptedWhenManyReleasesFail() {
		final List<Integer> order = new ArrayList<>();
		final var failures = IntStream.range(0, 9)
			.mapToObj(i -> new IOException("Failure " + i)).toList();
		final List<Lifecycle.ThrowingRunnable<IOException>> actions = new ArrayList<>();
		for (int i = 0; i < failures.size(); ++i) {
			final int index = i;
			actions.add(() -> { order.add(index); throw failures.get(index); });
		}
		final var thrown = Assert.expectThrows(IOException.class,
			() -> Lifecycle.ExtendedCloseable.of(actions).close());
		Assert.assertSame(thrown, failures.getLast());
		Assert.assertEquals(order, IntStream.iterate(8, i -> i >= 0, i -> i - 1).boxed().toList());
		final var suppressed = thrown.getSuppressed();
		Assert.assertTrue(suppressed.length > 0);
		Assert.assertEquals(List.of(suppressed), failures.reversed().subList(1, suppressed.length + 1));
	}

	@Test
	public void fatalLinkageFailureIsPropagatedImmediately() {
		final List<String> order = new ArrayList<>();
		final var failure = new LinkageError("Linkage unavailable");
		final Lifecycle.ExtendedCloseable<IOException> closeable = Lifecycle.ExtendedCloseable.of(
			() -> order.add("must not run"),
			() -> { order.add("fatal"); throw failure; }
		);
		Assert.assertSame(Assert.expectThrows(LinkageError.class, closeable::close), failure);
		Assert.assertEquals(order, List.of("fatal"));
	}

	@Test
	public void registeredResourcesCloseAfterInitialReleases() throws IOException {
		final List<String> order = new ArrayList<>();
		try (var resources = new Lifecycle.Resources<IOException>(
			List.of(() -> order.add("initial"))))
		{
			final var resource = new Object();
			Assert.assertSame(resources.add(resource, value -> {
				Assert.assertSame(value, resource);
				order.add("registered");
			}), resource);
		}
		Assert.assertEquals(order, List.of("registered", "initial"));
	}

	@Test
	public void varargsResourcesCloseInReverseOrder() throws IOException {
		final List<Integer> order = new ArrayList<>();
		try (var resources = new Lifecycle.Resources<IOException>(
			() -> order.add(1), () -> order.add(2)))
		{
			resources.add(3, order::add);
		}
		Assert.assertEquals(order, List.of(3, 2, 1));
	}

	@Test
	public void builtValueRetainsOwnershipUntilClose() throws IOException {
		final List<String> order = new ArrayList<>();
		final Lifecycle.Value<String, IOException> value = Lifecycle.Value.build(resources -> {
			resources.add("first", order::add);
			resources.add("second", order::add);
			return "payload";
		});
		Assert.assertEquals(value.get(), "payload");
		Assert.assertTrue(order.isEmpty());
		value.close();
		Assert.assertEquals(order, List.of("second", "first"));
	}

	@Test
	public void failedBuildBeforeAcquisitionPreservesFailure() {
		final var failure = new SQLException("Acquisition failed");
		final var thrown = Assert.expectThrows(SQLException.class,
			() -> Lifecycle.Value.<String, SQLException, IOException>build(_ -> {
				throw failure;
			}));
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(thrown.getSuppressed().length, 0);
	}

	@Test
	public void failedBuildReleasesAcquiredResourcesAndSuppressesCleanupFailure() {
		final List<String> order = new ArrayList<>();
		final var failure = new SQLException("Construction failed");
		final var cleanup = new IOException("Cleanup failed");
		final var thrown = Assert.expectThrows(SQLException.class,
			() -> Lifecycle.Value.<String, SQLException, IOException>build(resources -> {
				resources.add("first", order::add);
				resources.add("second", value -> { order.add(value); throw cleanup; });
				throw failure;
			}));
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{cleanup});
		Assert.assertEquals(order, List.of("second", "first"));
	}

	@Test
	public void failedInitializationReleasesFallbacksBeforeValue() {
		final List<String> order = new ArrayList<>();
		final var failure = new SQLException("Initialization failed");
		final var fallbackFailure = new IOException("Fallback failed");
		final var valueFailure = new IOException("Value release failed");
		final var value = Lifecycle.Value.<String, IOException>of("value", v -> {
			order.add(v);
			throw valueFailure;
		});
		final var thrown = Assert.expectThrows(SQLException.class, () -> value.<Exception>trying(
			_ -> { throw failure; },
			() -> { order.add("fallback first"); throw fallbackFailure; },
			() -> order.add("fallback second")
		));
		Assert.assertSame(thrown, failure);
		Assert.assertEquals(order, List.of("fallback second", "fallback first", "value"));
		Assert.assertEquals(thrown.getSuppressed(), new Throwable[]{fallbackFailure, valueFailure});
	}

	@Test
	public void successfulInitializationDoesNotRunFailureReleases() throws IOException {
		final List<String> order = new ArrayList<>();
		final var value = Lifecycle.Value.<String, IOException>of("value", order::add);
		value.trying(_ -> order.add("initialized"), () -> order.add("fallback"));
		Assert.assertEquals(order, List.of("initialized"));
		value.close();
		Assert.assertEquals(order, List.of("initialized", "value"));
	}

	@Test
	public void uncheckedCloseMapsOnlyFailures() {
		final var failure = new IOException("Close failed");
		final Lifecycle.ExtendedCloseable<IOException> failing =
			Lifecycle.ExtendedCloseable.of(() -> { throw failure; });
		final var thrown = Assert.expectThrows(UncheckedIOException.class,
			() -> failing.uncheckedClose(UncheckedIOException::new));
		Assert.assertSame(thrown.getCause(), failure);

		final var calls = new AtomicInteger();
		final Lifecycle.ExtendedCloseable<IOException> successful = calls::incrementAndGet;
		successful.uncheckedClose(_ -> { throw new AssertionError("Mapper must not run"); });
		Assert.assertEquals(calls.get(), 1);
	}

	@Test
	public void silentCloseOptionallyAttachesFailure() {
		final var failure = new IOException("Close failed");
		final var primary = new SQLException("Primary failure");
		final Lifecycle.ExtendedCloseable<IOException> value = () -> { throw failure; };
		value.silentClose();
		value.silentClose(primary);
		Assert.assertEquals(primary.getSuppressed(), new Throwable[]{failure});
	}

	private static void fail(final Throwable failure) throws IOException {
		if (failure instanceof IOException error) throw error;
		if (failure instanceof RuntimeException error) throw error;
		throw (Error)failure;
	}

}
