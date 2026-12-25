# Spec Delta: plugin/github-answers

## Purpose

How the factory reads GitHub's answer to one call, how it reads a rate limit, and how it reads a
listing that spans several pages. A failure of a call is never taken for a value, for "nothing
found" or for a missing permission, and no decision rests on the first page of a longer listing.

## ADDED Requirements

### Requirement: A call to GitHub has five answers
A call the factory makes to GitHub SHALL be answered with a value, "no such thing", "rate limited", "refused" or "unavailable". It SHALL be "no such thing" only for a status GitHub documents for a resource that is not there or not visible. It SHALL be "unavailable" when the transport failed or a server error outlasted the core's retries. Every other status that is not a success SHALL be "refused".
**Implements**: FR1 of answer-tracker-calls-once
**Notes**: The statuses are read in one place of the GitHub HTTP core, and the tracker and both checks receive the answer from it (design D1).

#### Scenario: A success is a value
- **WHEN** GitHub answers a call with a `2xx` status
- **THEN** the answer is the value, and it carries the body GitHub sent

#### Scenario: An unchanged resource is a value
- **WHEN** GitHub answers a conditional request with `304`
- **THEN** the answer is the value, and it carries the body of the earlier answer

#### Scenario: A resource that is not there is no such thing
- **WHEN** GitHub answers a call with `404` or `410`
- **THEN** the answer is "no such thing"

#### Scenario: A server error that outlasts the retries is unavailable
- **WHEN** GitHub answers every attempt of a call with `503`
- **THEN** the answer is "unavailable", and it names the status

#### Scenario: A transport failure that outlasts the retries is unavailable
- **WHEN** the connection is reset on every attempt of a call
- **THEN** the answer is "unavailable", and it names the failure of the transport

#### Scenario: A refusal status is refused
- **WHEN** GitHub answers a call with `401`, with `422`, or with a `403` that carries no rate-limit signal
- **THEN** the answer is "refused", and it carries the status and GitHub's words as untrusted tracker text

### Requirement: A failed answer is never read as a value
No consumer SHALL obtain a value, "nothing found" or "no permission" from an answer that is rate limited, refused or unavailable. A consumer with no case of its own for such an answer SHALL receive a failure that names what was asked, the status and GitHub's words. The failure SHALL NOT carry the credential.
**Implements**: FR2, NFR-O1, NFR-S1 of answer-tracker-calls-once

#### Scenario: An error body is never parsed as a listing
- **WHEN** GitHub refuses a listing and sends a JSON object as the body of the refusal
- **THEN** no consumer receives entries, an empty listing or a parse failure, and the consumer receives the refusal

#### Scenario: A consumer with no case of its own receives a failure
- **WHEN** a consumer that handles only a value asks, and the answer is unavailable
- **THEN** the consumer receives a failure that names what was asked and why GitHub did not answer

#### Scenario: A failure does not carry the credential
- **WHEN** a call made with a token is refused
- **THEN** the failure's message, its cause and every log line about it hold no part of the token

### Requirement: A rate limit is an answer of its own
A response that GitHub marks as a rate limit SHALL be answered "rate limited" with the time GitHub asked the client to wait. It SHALL NOT be answered "refused", and no consumer SHALL report it as a missing permission.
**Implements**: FR3 of answer-tracker-calls-once
**Notes**: How the wait is read is the requirement "The GitHub core waits out a rate limit it was told about" of `plugin/github-plugin`, which stands unchanged. GitHub's signal on a `403` has three documented forms: `x-ratelimit-remaining: 0`, a `retry-after` header, and a body that names a secondary rate limit (design D4).

#### Scenario: A 403 with the rate-limit signal is rate limited
- **WHEN** GitHub answers a call with `403`, `x-ratelimit-remaining: 0` and a reset time forty minutes after the response's `Date`
- **THEN** the answer is "rate limited" with a wait of forty minutes

#### Scenario: A 403 without the signal is refused
- **WHEN** GitHub answers a call with `403`, with neither `retry-after` nor `x-ratelimit-remaining: 0`, and with a body that names no secondary rate limit
- **THEN** the answer is "refused"

#### Scenario: A secondary rate limit that names no time is rate limited
- **WHEN** GitHub answers a call with `403`, with neither `retry-after` nor `x-ratelimit-remaining: 0`, and with a body that says a secondary rate limit was exceeded
- **THEN** the answer is "rate limited" with a wait of sixty seconds, and it is not "refused"

#### Scenario: A 429 is rate limited
- **WHEN** GitHub answers a call with `429` and `retry-after: 90`
- **THEN** the answer is "rate limited" with a wait of ninety seconds

### Requirement: No request is sent before a rate limit's wait has passed
After a rate-limited answer the GitHub HTTP core SHALL send no request through the connection that received it until the time to wait has passed. A call made earlier through that connection SHALL be answered "rate limited" with the time that is left and with the same instant at which the wait ends, and it SHALL return at once.
**Implements**: FR4, NFR-R1 of answer-tracker-calls-once
**Notes**: GitHub asks a client not to repeat requests during a rate limit and warns that an integration that keeps going may be banned. A connection is one admitted endpoint with one credential, as one consumer holds it (design D4).

#### Scenario: A call inside the wait sends nothing
- **WHEN** a call is answered "rate limited" with a wait of ten minutes, and a second call is made one minute later
- **THEN** the second call is answered "rate limited" with a wait of nine minutes
- **AND** GitHub receives no request for it

#### Scenario: Every answer of one wait names one instant
- **WHEN** a call is answered "rate limited" with a wait of ten minutes, and two further calls are made one and five minutes later
- **THEN** all three answers name the same instant at which the wait ends

#### Scenario: A call after the wait is sent
- **WHEN** the wait of a rate-limited answer has passed and a call is made
- **THEN** the request is sent, and its answer is read as any other

#### Scenario: A call inside the wait does not block its thread
- **WHEN** a call is made inside the wait of a rate limit
- **THEN** it returns without sleeping

### Requirement: A listing is read to its end or to a stated bound
A listing that GitHub hands out in pages SHALL be read through one reader. The reader SHALL ask for further pages until the listing ends or until a bound of ten pages is reached, and it SHALL say which of the two happened. It SHALL learn the end from the `Link` header, or from the collection's own count where the endpoint documents one. A page that is not answered with a value SHALL fail the whole read with that answer.
**Implements**: FR6, NFR-P1, NFR-P2, NFR-R4 of answer-tracker-calls-once
**Notes**: Documented by GitHub, not measured here: a listing holds at most one hundred entries a page, and a response that has a further page carries a `Link` header with `rel="next"` (design D3). Which listing ends by which signal is the table of design D7.

#### Scenario: A listing of one page costs one request
- **WHEN** a listing of forty entries is read
- **THEN** one request is sent, and the reader says the listing ended

#### Scenario: A listing of three pages is read in order
- **WHEN** a listing of two hundred and fifty entries is read
- **THEN** three requests are sent, the entries are handed over in GitHub's order, and the reader says the listing ended

#### Scenario: A listing longer than the bound is said to be cut
- **WHEN** a listing whose tenth page still marks a next page is read
- **THEN** ten requests are sent, and the reader says it stopped at the bound

#### Scenario: A counted listing ends by its count
- **WHEN** a listing whose body names a total of one hundred and fifty entries is read from a server that sends no `Link` header
- **THEN** two requests are sent, and the reader says the listing ended

#### Scenario: A page that fails fails the read
- **WHEN** the second page of a listing is answered "unavailable"
- **THEN** the read is answered "unavailable", and no consumer receives the first page as the listing

#### Scenario: An unchanged page costs no rate-limit budget
- **WHEN** a listing of two pages is read twice and nothing changed between the reads
- **THEN** each request of the second read is conditional, and GitHub answers each with `304`

### Requirement: The address of a further page is built by the factory
The reader of a listing SHALL build the address of each further page from the path it was asked for and a page number. It SHALL NOT request a URL that GitHub sent in a header. Every page SHALL pass the egress guard like any other request.
**Implements**: NFR-S2, NFR-S3 of answer-tracker-calls-once

#### Scenario: A next link that names another host is not followed
- **WHEN** the first page of a listing carries a `Link` header whose `rel="next"` URL names another host
- **THEN** the second request goes to the admitted endpoint, for the same path with the page number two

### Requirement: A consumer may stop a listing early
A consumer that needs only the first entries of a listing SHALL be able to stop the read after a page, and the reader SHALL then send no further request.
**Implements**: NFR-P3 of answer-tracker-calls-once

#### Scenario: A satisfied consumer costs no further page
- **WHEN** a consumer that needs five entries reads a listing of three pages and stops after the first page
- **THEN** one request is sent

### Requirement: A cancellation and the guard's refusals are not answers
An interrupted call SHALL stay a cancellation that leaves the thread's interrupt set. A hop the egress guard refused and an answer that outran the size bound SHALL stay the failures they are today. None of the three SHALL be answered "unavailable", and none SHALL be retried.
**Implements**: NFR-R2 of answer-tracker-calls-once

#### Scenario: An interrupted call is not unavailable
- **WHEN** the calling thread is interrupted while a call waits on GitHub
- **THEN** the call fails as a cancellation, the interrupt is still set, and no consumer receives "unavailable"

#### Scenario: A refused hop is not unavailable
- **WHEN** the egress guard refuses a hop of a call
- **THEN** the call fails with the guard's refusal after one attempt, and no consumer receives "unavailable"

### Requirement: The adapters read no status and name no page size
The production sources of the GitHub tracker adapter and of the SCM checks SHALL read no status of a GitHub response and SHALL name no page size or page number. The failure types the tracker adapter declares SHALL be a listed few. One architecture spec SHALL hold all three, and a file outside its lists SHALL fail the build.
**Implements**: FR15 of answer-tracker-calls-once

#### Scenario: A new reader of a status fails the build
- **WHEN** a production file of the tracker adapter compares the status of a GitHub response with a number
- **THEN** the architecture spec fails and names the file

#### Scenario: A listing that names its own page size fails the build
- **WHEN** a production file of the tracker adapter or of the SCM checks spells `per_page`
- **THEN** the architecture spec fails and names the file

#### Scenario: A new failure type of the tracker adapter fails the build
- **WHEN** the tracker adapter declares an exception type that the spec does not list
- **THEN** the architecture spec fails and names the type
