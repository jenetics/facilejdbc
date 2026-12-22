-- HSQLDB schema for the JPX GPX 1.0 and 1.1 model.
-- Uses the same table and column names as gpx-psql.sql.
--
-- JPX maps GPX 1.0 root metadata and url/urlname pairs into the same
-- Metadata, Person and Link classes used for GPX 1.1.
-- Read ordered collections by position. Positions are zero-based and gaps
-- are allowed. Nullable owner columns are excluded from uniqueness checks
-- when they are NULL, so one UNIQUE constraint per parent preserves ordering.
--
-- Coordinates are WGS84 decimal degrees, lengths are metres and speeds
-- are metres per second. Instant values use nanosecond-precision timestamps
-- with time zone. Durations use seconds and nanoseconds.
--
-- Store each complete extensions document as CLOB text. The repository binds
-- and reads serialized XML as text, using the same statements as on PostgreSQL.
-- The application checks that the XML is well formed when reading it.
--
-- Run once in a fresh HSQLDB database as a user with DBA rights.
-- Import each complete object graph in one transaction.

CREATE SCHEMA gpx AUTHORIZATION DBA;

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

CREATE DOMAIN gpx.extensions AS CLOB;

CREATE TABLE gpx.document (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    version VARCHAR(3) NOT NULL CHECK (version IN ('1.0', '1.1')),
    creator CLOB NOT NULL,
    extensions gpx.extensions
);

-- Row absence represents Optional.empty(); an empty metadata object can
-- still have its own row. The same applies to the optional Person object.
CREATE TABLE gpx.metadata (
    document_id BIGINT PRIMARY KEY
        REFERENCES gpx.document(id) ON DELETE CASCADE,
    name CLOB,
    description CLOB,
    time TIMESTAMP(9) WITH TIME ZONE,
    keywords CLOB,
    extensions gpx.extensions
);

CREATE TABLE gpx.person (
    metadata_id BIGINT PRIMARY KEY
        REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    name CLOB,
    email_id CLOB,
    email_domain CLOB,

    CONSTRAINT person_email_complete CHECK (
        (email_id IS NULL) = (email_domain IS NULL)
    )
);

CREATE TABLE gpx.copyright (
    metadata_id BIGINT PRIMARY KEY
        REFERENCES gpx.metadata(document_id) ON DELETE CASCADE,
    author CLOB NOT NULL,
    year INTEGER CHECK (year BETWEEN -999999999 AND 999999999),
    license CLOB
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
    name CLOB,
    comment CLOB,
    description CLOB,
    source CLOB,
    number gpx.uint,
    type CLOB,
    extensions gpx.extensions,

    CONSTRAINT route_position_unique UNIQUE (document_id, position)
);

CREATE TABLE gpx.track (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT NOT NULL
        REFERENCES gpx.document(id) ON DELETE CASCADE,
    position gpx.uint NOT NULL,
    name CLOB,
    comment CLOB,
    description CLOB,
    source CLOB,
    number gpx.uint,
    type CLOB,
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
    time TIMESTAMP(9) WITH TIME ZONE,
    magnetic_variation gpx.degrees,
    geoid_height DOUBLE PRECISION,
    name CLOB,
    comment CLOB,
    description CLOB,
    source CLOB,
    symbol CLOB,
    type CLOB,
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
    href CLOB NOT NULL,
    text CLOB,
    type CLOB,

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
