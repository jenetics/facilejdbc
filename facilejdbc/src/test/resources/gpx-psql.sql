/*
 * PostgreSQL schema for the io.jenetics.jpx data model.
 *
 * Model: https://github.com/jenetics/jpx
 * GPX 1.1: https://www.topografix.com/GPX/1/1/
 *
 * GPX.getVersion() selects 1.0 or 1.1 when reconstructing the document.
 * JPX normalizes GPX 1.0's root metadata into Metadata/Person, including
 * author/email and url/urlname (Person.link). GPX 1.1's metadata element maps
 * to the same tables. Route/Track/WayPoint url/urlname pairs become Links.
 * Store the union of both models: do not discard course, speed, copyright,
 * links or extensions based on the document version.
 *
 * GPX -> document; Metadata -> metadata; Person/Email -> person;
 * Copyright -> copyright; Bounds -> bounds; Route -> route; Track -> track;
 * TrackSegment -> track_segment; WayPoint -> way_point; Link -> link.
 *
 * Ordered collections use zero-based positions; reconstruct with ORDER BY
 * position, never by generated ID, timestamp or coordinates. Gaps are allowed.
 * Repeated points/links and empty routes/tracks/segments are retained.
 * Each child is owned by exactly one parent and is deleted with that parent.
 *
 * Lengths are metres, speeds metres/second, coordinates WGS84 decimal degrees.
 * Double-valued JPX fields use DOUBLE PRECISION. UInt uses INTEGER because JPX
 * accepts only nonnegative Java int values, not the full XML unsignedInt range.
 * URI and free-text values are TEXT without arbitrary length limits.
 *
 * Instant values use TIMESTAMP WITH TIME ZONE at PostgreSQL's microsecond
 * precision and within its timestamp range. The example's SqlTypeMapper
 * converts Instant to UTC OffsetDateTime for JDBC bindings. Read an OffsetDateTime
 * and call toInstant(). Values represent instants, independent of the session
 * time zone; sub-microsecond precision is rounded on storage.
 * Duration values use getSeconds()/getNano(). Nullable pairs must be entirely
 * present or absent; rebuild with Duration.ofSeconds. This preserves duration
 * nanoseconds without interval calendar semantics.
 *
 * Extensions contain the complete, namespace-aware <extensions> DOM document,
 * including declarations needed by its children. The repository binds XML
 * strings with CAST(... AS xml) and reads them as strings.
 * PostgreSQL checks XML well-formedness, not GPX XSD validity. This schema
 * stores parsed JPX values; it does not archive the original XML bytes or
 * promise that converting between GPX versions preserves every XML field.
 *
 * Run once in an existing database; no database, role or PostGIS setup needed:
 *     psql -v ON_ERROR_STOP=1 -d example -f gpx-psql.sql
 * Import each complete object graph in one transaction.
 */

BEGIN;

CREATE SCHEMA gpx;

CREATE DOMAIN gpx.latitude AS DOUBLE PRECISION
    CHECK (VALUE BETWEEN -90 AND 90);

-- JPX Longitude includes both -180 and +180.
CREATE DOMAIN gpx.longitude AS DOUBLE PRECISION
    CHECK (VALUE BETWEEN -180 AND 180);

CREATE DOMAIN gpx.degrees AS DOUBLE PRECISION
    CHECK (VALUE >= 0 AND VALUE < 360);

CREATE DOMAIN gpx.uint AS INTEGER
    CHECK (VALUE >= 0);

CREATE DOMAIN gpx.nanosecond AS INTEGER
    CHECK (VALUE BETWEEN 0 AND 999999999);

CREATE DOMAIN gpx.extensions AS XML
    CHECK (VALUE IS NULL OR VALUE IS DOCUMENT);

CREATE TABLE gpx.document (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    version TEXT NOT NULL CHECK (version IN ('1.0', '1.1')),
    creator TEXT NOT NULL,
    extensions gpx.extensions
);

-- Row absence represents Optional.empty(); an empty metadata object can
-- still have its own row. The same applies to the optional Person object.
CREATE TABLE gpx.metadata (
    document_id BIGINT PRIMARY KEY
        REFERENCES gpx.document(id) ON DELETE CASCADE,
    name TEXT,
    description TEXT,
    time TIMESTAMP WITH TIME ZONE,
    keywords TEXT,
    extensions gpx.extensions
);

CREATE TABLE gpx.person (
    metadata_id BIGINT PRIMARY KEY
        REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    name TEXT,
    email_id TEXT,
    email_domain TEXT,

    CONSTRAINT person_email_complete CHECK (
        (email_id IS NULL) = (email_domain IS NULL)
    )
);

CREATE TABLE gpx.copyright (
    metadata_id BIGINT PRIMARY KEY
        REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    author TEXT NOT NULL,
    year INTEGER CHECK (year BETWEEN -999999999 AND 999999999),
    license TEXT
);

CREATE TABLE gpx.bounds (
    metadata_id BIGINT PRIMARY KEY
        REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    min_latitude gpx.latitude NOT NULL,
    min_longitude gpx.longitude NOT NULL,
    max_latitude gpx.latitude NOT NULL,
    max_longitude gpx.longitude NOT NULL
);

CREATE TABLE gpx.route (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT NOT NULL
        REFERENCES gpx.document(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    name TEXT,
    comment TEXT,
    description TEXT,
    source TEXT,
    number gpx.uint,
    type TEXT,
    extensions gpx.extensions,

    CONSTRAINT route_position_unique UNIQUE (document_id, position)
);

CREATE TABLE gpx.track (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT NOT NULL
        REFERENCES gpx.document(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    name TEXT,
    comment TEXT,
    description TEXT,
    source TEXT,
    number gpx.uint,
    type TEXT,
    extensions gpx.extensions,

    CONSTRAINT track_position_unique UNIQUE (document_id, position)
);

CREATE TABLE gpx.track_segment (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    track_id BIGINT NOT NULL
        REFERENCES gpx.track(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    extensions gpx.extensions,

    CONSTRAINT track_segment_position_unique UNIQUE (track_id, position)
);

-- WayPoint is shared by GPX.wayPoints, Route.points and TrackSegment.points.
-- The single populated owner column determines wpt, rtept or trkpt; a route
-- point cannot simultaneously be a document waypoint or a track point.
CREATE TABLE gpx.way_point (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT REFERENCES gpx.document(id) ON DELETE CASCADE,
    route_id BIGINT REFERENCES gpx.route(id) ON DELETE CASCADE,
    segment_id BIGINT REFERENCES gpx.track_segment(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    latitude gpx.latitude NOT NULL,
    longitude gpx.longitude NOT NULL,
    elevation DOUBLE PRECISION,
    speed DOUBLE PRECISION,
    time TIMESTAMP WITH TIME ZONE,
    magnetic_variation gpx.degrees,
    geoid_height DOUBLE PRECISION,
    name TEXT,
    comment TEXT,
    description TEXT,
    source TEXT,
    symbol TEXT,
    type TEXT,
    fix TEXT CHECK (fix IN ('none', '2d', '3d', 'dgps', 'pps')),
    sat gpx.uint,
    hdop DOUBLE PRECISION,
    vdop DOUBLE PRECISION,
    pdop DOUBLE PRECISION,
    age_of_dgps_data_seconds BIGINT,
    age_of_dgps_data_nano gpx.nanosecond,
    dgps_id INTEGER CHECK (dgps_id BETWEEN 0 AND 1023),
    course gpx.degrees,
    extensions gpx.extensions,

    CONSTRAINT way_point_one_owner CHECK (
        num_nonnulls(document_id, route_id, segment_id) = 1
    ),
    CONSTRAINT way_point_dgps_age_complete CHECK (
        (age_of_dgps_data_seconds IS NULL) = (age_of_dgps_data_nano IS NULL)
    )
);

-- Partial indexes enforce ordering per owner and support loading/deleting each
-- parent's children. Equal coordinates and repeated timestamps remain valid.
CREATE UNIQUE INDEX way_point_document_position
    ON gpx.way_point(document_id, position) WHERE document_id IS NOT NULL;

CREATE UNIQUE INDEX way_point_route_position
    ON gpx.way_point(route_id, position) WHERE route_id IS NOT NULL;

CREATE UNIQUE INDEX way_point_segment_position
    ON gpx.way_point(segment_id, position) WHERE segment_id IS NOT NULL;

-- Person.link is optional and singular. The other four owners have ordered
-- List<Link> collections. Link rows are values owned by their parent, not
-- shared entities, so identical/repeated links are permitted.
CREATE TABLE gpx.link (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    metadata_id BIGINT REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    person_id BIGINT REFERENCES gpx.person(metadata_id) ON DELETE CASCADE,
    route_id BIGINT REFERENCES gpx.route(id) ON DELETE CASCADE,
    track_id BIGINT REFERENCES gpx.track(id) ON DELETE CASCADE,
    way_point_id BIGINT REFERENCES gpx.way_point(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    href TEXT NOT NULL,
    text TEXT,
    type TEXT,

    CONSTRAINT link_one_owner CHECK (
        num_nonnulls(metadata_id, person_id, route_id, track_id, way_point_id) = 1
    ),
    CONSTRAINT person_link_position CHECK (person_id IS NULL OR position = 0)
);

CREATE UNIQUE INDEX link_metadata_position
    ON gpx.link(metadata_id, position) WHERE metadata_id IS NOT NULL;

CREATE UNIQUE INDEX link_person_unique
    ON gpx.link(person_id) WHERE person_id IS NOT NULL;

CREATE UNIQUE INDEX link_route_position
    ON gpx.link(route_id, position) WHERE route_id IS NOT NULL;

CREATE UNIQUE INDEX link_track_position
    ON gpx.link(track_id, position) WHERE track_id IS NOT NULL;

CREATE UNIQUE INDEX link_way_point_position
    ON gpx.link(way_point_id, position) WHERE way_point_id IS NOT NULL;

COMMIT;
