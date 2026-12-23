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

import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measure the cost of building one bound query from prebuilt parameters.
 * The two paths produce equivalent queries for the same template.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
public class ChainedBindingBenchmark {

	@org.openjdk.jmh.annotations.Param({"4", "16", "64"})
	public int size;

	private Query template;
	private Param[] params;

	@Setup
	public void setup() {
		params = IntStream.range(0, size)
			.mapToObj(i -> Param.value("p" + i, i))
			.toArray(Param[]::new);
		template = Query.of(IntStream.range(0, size)
			.mapToObj(i -> ":p" + i)
			.collect(Collectors.joining(", ", "VALUES (", ")")));
	}

	@Benchmark
	public Query chained() {
		var query = template;
		for (var param : params) {
			query = query.on(param);
		}
		return query;
	}

	@Benchmark
	public Query singleCall() {
		return template.on(params);
	}

}
