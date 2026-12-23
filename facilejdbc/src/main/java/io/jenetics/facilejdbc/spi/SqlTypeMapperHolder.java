/*
 * Java Genetic Algorithm Library (@__identifier__@).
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
package io.jenetics.facilejdbc.spi;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.ServiceLoader;
import java.util.ServiceLoader.Provider;
import java.util.function.Function;

/**
 * Converter holder class for lazy loading.
 *
 * @author <a href="mailto:franz.wilhelmstoetter@gmail.com">Franz Wilhelmstötter</a>
 * @version 1.0
 * @since 1.0
 */
final class SqlTypeMapperHolder {
	static final SqlTypeMapperHolder INSTANCE = new SqlTypeMapperHolder();

	private final Function<Object, Object> mapper;

	private SqlTypeMapperHolder() {
		final SqlTypeMapper[] converters =
			ServiceLoader.load(SqlTypeMapper.class).stream()
				.map(Provider::get)
				.toArray(SqlTypeMapper[]::new);

		if (converters.length == 0) {
			mapper = Function.identity();
		} else if (converters.length == 1) {
			mapper = converters[0]::convert;
		} else {
			mapper = value -> {
				for (final SqlTypeMapper converter : converters) {
					final Object convertedValue = converter.convert(value);
					if (convertedValue != value) {
						return convertedValue;
					}
				}

				return value;
			};
		}
	}

	Object map(final Object value) {
		return mapper.apply(unwrap(value));
	}

	private static Object unwrap(final Object value) {
		return switch (value) {
			case Optional<?> opt -> opt.orElse(null);
			case OptionalInt opt -> opt.isPresent() ? opt.getAsInt() : null;
			case OptionalLong opt -> opt.isPresent() ? opt.getAsLong() : null;
			case OptionalDouble opt -> opt.isPresent() ? opt.getAsDouble() : null;
			case null, default -> value;
		};
	}

}
