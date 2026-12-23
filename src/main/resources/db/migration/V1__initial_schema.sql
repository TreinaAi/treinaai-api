CREATE TABLE app_user (
    id UUID PRIMARY KEY,
    email VARCHAR(320) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE api_session (
    token_hash CHAR(64) PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX api_session_user_id_idx ON api_session(user_id);
CREATE INDEX api_session_expires_at_idx ON api_session(expires_at);

CREATE TABLE login_attempt (
    login_key CHAR(64) PRIMARY KEY,
    failures INTEGER NOT NULL,
    window_started_at TIMESTAMPTZ NOT NULL,
    locked_until TIMESTAMPTZ
);

CREATE TABLE workout_session (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    client_id UUID NOT NULL,
    training_date DATE NOT NULL,
    content_hash CHAR(64) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT workout_session_user_client_unique UNIQUE (user_id, client_id)
);
CREATE INDEX workout_session_list_idx ON workout_session(user_id, training_date DESC, client_id ASC);

CREATE TABLE body_measurement (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    client_id UUID NOT NULL,
    measurement_date DATE NOT NULL,
    content_hash CHAR(64) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT body_measurement_user_client_unique UNIQUE (user_id, client_id)
);
CREATE INDEX body_measurement_list_idx ON body_measurement(user_id, measurement_date DESC, client_id ASC);
