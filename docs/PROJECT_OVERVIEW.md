# Project overview
EcoTrack 2.0 re-engineers EcoTrack as a responsive web platform for citizens, workers, sellers and administrators. One account may hold multiple authorized roles. Core stack: Java 21, Spring Boot, Spring Security, JPA/Hibernate, MySQL, React/Vite, Maven Wrapper and npm.

The twelve modules are identity, civic complaints, worker assignment, worker tasks, green marketplace, orders/payments, EcoMate AI, carbon management, gamification, EcoConnect, notifications and administration. See REQUIREMENTS.md for normative scope. Use fresh synthetic development data. No legacy import, including live Firebase data, is authorized. Native apps and guaranteed background GPS are excluded from initial scope. Advanced scope is retained and delivered incrementally.

## Approved system design

The [architecture](ARCHITECTURE.md) separates identity, civic operations, commerce, EcoMate, carbon, rewards, community and notifications. A ninth service builds permission-scoped analytics projections. Each service owns its MySQL database and administrative actions. Four portals share one React/TypeScript client and gateway BFF. REST supports immediate decisions, RabbitMQ carries committed facts and SSE delivers updates.
