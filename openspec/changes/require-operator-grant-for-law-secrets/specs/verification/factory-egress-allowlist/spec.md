## MODIFIED Requirements

### Requirement: A redirect hop keeps the request's meaning
On a redirect the guarded exchange SHALL re-judge the target and send the next hop as the HTTP
semantics of the status prescribe: a `301` or `302` hop SHALL turn only a `POST` into a `GET`
without a body or `Content-*` headers and keep every other method, a `303` hop SHALL be such a
`GET`, a `307` or `308` hop SHALL keep method and body; a downgrade to `http` and a
hop onto a visited URL SHALL be refused; hops SHALL be bounded.
**Implements**: FR15 of migrate-verify-to-executor-contract; FR8 of require-operator-grant-for-law-secrets
**Notes**: The headers a hop carries are the requirement "A cross-host hop carries no credential". The method rule is RFC 9110 §15.4.2–15.4.4 as the JDK's `RedirectFilter` implements it (lines 89-96 on JDK 25.0.3+9).

#### Scenario: A see-other redirect becomes a GET
- **WHEN** a `POST` is answered with `303` to another location on the same host
- **THEN** the next hop is a `GET` of that location with no body and no `Content-*` header, and the consumer receives its answer

#### Scenario: A moved POST becomes a GET
- **WHEN** a `POST` to a transferred repository is answered with `301` to the repository's new location on the same host
- **THEN** the next hop is a `GET` of that location with no body and no `Content-*` header

#### Scenario: A temporary redirect keeps method and body
- **WHEN** a `PATCH` with a body is answered with `307` to another location on the same host
- **THEN** the next hop is a `PATCH` of that location carrying the same body

#### Scenario: A redirect loop is refused
- **WHEN** a request to location A is redirected to B and B redirects back to A
- **THEN** the hop back to A is refused naming the loop, within the hop bound, and no further request is sent

#### Scenario: A moved DELETE stays a DELETE
- **WHEN** a tracker `DELETE` is answered with `301` to the repository's new location on the same host
- **THEN** the next hop is a `DELETE` of that location, and a `PATCH` answered the same way stays a `PATCH`

#### Scenario: A downgrade redirect is refused
- **WHEN** an `https` request is answered with a redirect to an `http` URL
- **THEN** the hop is refused before any connection, naming the downgrade

### Requirement: A cross-host hop carries no credential
A redirect hop to another origin SHALL carry only the safe headers: `Accept`, `Accept-Language`,
`User-Agent`, and the `Content-*` headers of a hop that keeps its body. A hop to the same origin
SHALL carry every header. An origin SHALL be a scheme, a host and a port.
**Implements**: FR15 of migrate-verify-to-executor-contract; FR8, NFR-S3 of require-operator-grant-for-law-secrets
**Notes**: RFC 9110 §15.4 asks a client to consider removing the headers its caller added, beyond `Authorization` and `Cookie`. A list of headers to keep cannot miss a credential header a consumer or a manifest named. A subdomain is another origin.

#### Scenario: A cross-host redirect carries no credential but keeps negotiation
- **WHEN** an admitted host redirects to another admitted host
- **THEN** the second request carries no `Authorization` and no `Cookie`, and still carries the first request's `Accept` and `User-Agent`

#### Scenario: A credential in a custom header does not cross
- **WHEN** a request carrying a credential in `X-Api-Key` is redirected to another admitted host
- **THEN** the second request carries no `X-Api-Key`

#### Scenario: Another port is another origin
- **WHEN** a request to `https://ci.example.com` is redirected to `https://ci.example.com:8443`
- **THEN** the second request carries only the safe headers

#### Scenario: A same-origin redirect keeps every header
- **WHEN** a request carrying `Authorization` and `X-Api-Key` is redirected to another path of the same scheme, host and port
- **THEN** the second request carries both headers
