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
import static io.jenetics.facilejdbc.RowParser.int64;

import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import io.jenetics.facilejdbc.Dctor;
import io.jenetics.facilejdbc.Query;
import io.jenetics.facilejdbc.RowParser;
import io.jenetics.jpx.DGPSStation;
import io.jenetics.jpx.Degrees;
import io.jenetics.jpx.Fix;
import io.jenetics.jpx.Latitude;
import io.jenetics.jpx.Length;
import io.jenetics.jpx.Longitude;
import io.jenetics.jpx.Speed;
import io.jenetics.jpx.UInt;
import io.jenetics.jpx.WayPoint;

final class WayPointAccess {

	private WayPointAccess() {
	}

	private static final Dctor<WayPoint> DCTOR = Dctor.of(
		field("latitude", point -> point.getLatitude().doubleValue()),
		field("longitude", point -> point.getLongitude().doubleValue()),
		field("elevation", point -> point.getElevation().map(Length::doubleValue).orElse(null)),
		field("speed", point -> point.getSpeed().map(Speed::doubleValue).orElse(null)),
		field("time", point -> point.getTime().map(time -> time.atOffset(ZoneOffset.UTC)).orElse(null)),
		field("magnetic_variation", point -> point.getMagneticVariation().map(Degrees::doubleValue).orElse(null)),
		field("geoid_height", point -> point.getGeoidHeight().map(Length::doubleValue).orElse(null)),
		field("name", point -> point.getName().orElse(null)),
		field("comment", point -> point.getComment().orElse(null)),
		field("description", point -> point.getDescription().orElse(null)),
		field("source", point -> point.getSource().orElse(null)),
		field("symbol", point -> point.getSymbol().orElse(null)),
		field("type", point -> point.getType().orElse(null)),
		field("fix", point -> point.getFix().map(Fix::getValue).orElse(null)),
		field("sat", point -> point.getSat().map(UInt::intValue).orElse(null)),
		field("hdop", point -> point.getHdop().orElse(null)),
		field("vdop", point -> point.getVdop().orElse(null)),
		field("pdop", point -> point.getPdop().orElse(null)),
		field("age_of_dgps_data_seconds", point -> point.getAgeOfGPSData().map(Duration::getSeconds).orElse(null)),
		field("age_of_dgps_data_nano", point -> point.getAgeOfGPSData().map(Duration::getNano).orElse(null)),
		field("dgps_id", point -> point.getDGPSID().map(DGPSStation::intValue).orElse(null)),
		field("course", point -> point.getCourse().map(Degrees::doubleValue).orElse(null)),
		field("extensions", point -> XmlExtensions.encode(point.getExtensions().orElse(null)))
	);

	private static final RowParser<WayPoint> PARSER = (row, _) -> {
		final var elevation = row.getObject("elevation", Double.class);
		final var speed = row.getObject("speed", Double.class);
		final var time = row.getObject("time", OffsetDateTime.class);
		final var magneticVariation = row.getObject("magnetic_variation", Double.class);
		final var geoidHeight = row.getObject("geoid_height", Double.class);
		final var fix = row.getString("fix");
		final var sat = row.getObject("sat", Integer.class);
		final var ageSeconds = row.getObject("age_of_dgps_data_seconds", Long.class);
		final var dgpsId = row.getObject("dgps_id", Integer.class);
		final var course = row.getObject("course", Double.class);
		return WayPoint.of(
			Latitude.ofDegrees(row.getDouble("latitude")),
			Longitude.ofDegrees(row.getDouble("longitude")),
			elevation == null ? null : Length.of(elevation, Length.Unit.METER),
			speed == null ? null : Speed.of(speed, Speed.Unit.METERS_PER_SECOND),
			time == null ? null : time.toInstant(),
			magneticVariation == null ? null : Degrees.ofDegrees(magneticVariation),
			geoidHeight == null ? null : Length.of(geoidHeight, Length.Unit.METER),
			row.getString("name"), row.getString("comment"), row.getString("description"),
			row.getString("source"), LinkAccess.select(LinkAccess.Owner.WAY_POINT, row.getLong("id")),
			row.getString("symbol"), row.getString("type"),
			fix == null ? null : Fix.ofName(fix).orElseThrow(), sat == null ? null : UInt.of(sat),
			row.getObject("hdop", Double.class), row.getObject("vdop", Double.class),
			row.getObject("pdop", Double.class),
			ageSeconds == null ? null : Duration.ofSeconds(ageSeconds, row.getInt("age_of_dgps_data_nano")),
			dgpsId == null ? null : DGPSStation.of(dgpsId),
			course == null ? null : Degrees.ofDegrees(course),
			XmlExtensions.decode(row.getString("extensions"))
		);
	};

	private static final String COLUMNS = """
		position, latitude, longitude, elevation, speed, time,
		magnetic_variation, geoid_height, name, comment, description, source,
		symbol, type, fix, sat, hdop, vdop, pdop, age_of_dgps_data_seconds,
		age_of_dgps_data_nano, dgps_id, course, extensions
		""";

	enum Owner {
		DOCUMENT("document_id"),
		ROUTE("route_id"),
		SEGMENT("segment_id");

		private final Query insert;
		private final Query select;

		Owner(final String column) {
			insert = Query.of("""
				INSERT INTO gpx.way_point(%s, %s)
				VALUES (:owner, :position, :latitude, :longitude, :elevation, :speed, :time,
					:magnetic_variation, :geoid_height, :name, :comment, :description, :source,
					:symbol, :type, :fix, :sat, :hdop, :vdop, :pdop, :age_of_dgps_data_seconds,
					:age_of_dgps_data_nano, :dgps_id, :course, CAST(:extensions AS xml))
				RETURNING id
				""".formatted(column, COLUMNS));
			select = Query.of("""
				SELECT id, %s FROM gpx.way_point WHERE %s = :owner ORDER BY position
				""".formatted(COLUMNS, column));
		}

	}

	static void insert(final Owner owner, final long id, final List<WayPoint> points)
		throws SQLException
	{
		final var query = owner.insert.on(value("owner", id));
		int position = 0;
		for (var point : points) {
			final long pointId = query.on(value("position", position++))
				.on(point, DCTOR).as(int64("id").single());
			LinkAccess.insert(LinkAccess.Owner.WAY_POINT, pointId, point.getLinks());
		}
	}

	static List<WayPoint> select(final Owner owner, final long id) throws SQLException {
		return owner.select.on(value("owner", id)).as(PARSER.list());
	}

}
