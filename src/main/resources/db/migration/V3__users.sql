-- Sign-in accounts. ADMIN = operator console; CUSTOMER = customer portal, bound to one customer.
CREATE TABLE app_user (
    username      VARCHAR(64) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(16)  NOT NULL CHECK (role IN ('ADMIN', 'CUSTOMER')),
    customer_id   VARCHAR(64),
    display_name  VARCHAR(200),
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ,
    CHECK (role <> 'CUSTOMER' OR customer_id IS NOT NULL)
);
CREATE INDEX app_user_customer ON app_user (customer_id);
