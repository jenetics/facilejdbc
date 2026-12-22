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
 * including declarations needed by its children. The repository binds and
 * reads serialized XML as text, using the same statements as on HSQLDB.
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

CREATE DOMAIN gpx.extensions AS TEXT
    CHECK (VALUE IS NULL OR xml_is_well_formed_document(VALUE));

CREATE TABLE gpx.document (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    version VARCHAR(3) NOT NULL CHECK (version IN ('1.0', '1.1')),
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
    fix VARCHAR(4) CHECK (fix IN ('none', '2d', '3d', 'dgps', 'pps')),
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
        (CASE WHEN document_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN route_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN segment_id IS NULL THEN 0 ELSE 1 END) = 1
    ),
    CONSTRAINT way_point_dgps_age_complete CHECK (
        (age_of_dgps_data_seconds IS NULL) = (age_of_dgps_data_nano IS NULL)
    ),
    CONSTRAINT way_point_document_position UNIQUE (document_id, position),
    CONSTRAINT way_point_route_position UNIQUE (route_id, position),
    CONSTRAINT way_point_segment_position UNIQUE (segment_id, position)
);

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
        (CASE WHEN metadata_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN person_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN route_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN track_id IS NULL THEN 0 ELSE 1 END) +
        (CASE WHEN way_point_id IS NULL THEN 0 ELSE 1 END) = 1
    ),
    CONSTRAINT person_link_position CHECK (person_id IS NULL OR position = 0),
    CONSTRAINT link_metadata_position UNIQUE (metadata_id, position),
    CONSTRAINT link_person_unique UNIQUE (person_id),
    CONSTRAINT link_route_position UNIQUE (route_id, position),
    CONSTRAINT link_track_position UNIQUE (track_id, position),
    CONSTRAINT link_way_point_position UNIQUE (way_point_id, position)
);

COMMIT;
