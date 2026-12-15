# Orchestrator — Package Structure

Where a class goes is decided by two things: **which modules use it** (that picks the module) and
**what role it plays** (that picks the package). This document lists the packages and the rules for
each of them.

## Which module

| Module         | Holds                                                                                        |
|----------------|----------------------------------------------------------------------------------------------|
| `common`       | Data classes used by **two or more** modules (orchestrator and collection-pipeline, core, …) |
| `orchestrator` | Everything only the orchestrator uses, including the HTTP classes only the frontend consumes |

A class lives in the module that uses it. When a second module starts needing it, move it to
`common` at that point instead of putting it there in advance. Parts of a shared class (the
types of its fields, its nested and sealed variants, its serializers) are shared too or stay private.

## `model` — data classes

`common.model` and `orchestrator.model` have the same layout:

| Package          | Contains                                                                                    | Naming                                                             |
|------------------|---------------------------------------------------------------------------------------------|--------------------------------------------------------------------|
| `request/`       | Classes used **only** as an HTTP request body                                               | `<Verb><Noun>Request`                                              |
| `response/`      | Shapes that exist **only because of the HTTP API**: envelopes, results of an action, errors | `<Noun>Response`, or `<Verb><Noun>Response` for an action's result |
| `domain/`        | The things the system works with (runs, collections, presets, validation jobs, …)           | plain singular noun, no technical suffix                           |

What decides is the meaning, not where a class happens to be used today: a validation job is a domain
class even though it is only ever displayed. An endpoint returns a domain class as-is, and a list of them
as a plain JSON array, without a wrapper; it gets a `…Response` wrapper only when the body needs more than
the items (e.g. pagination fields). A part used only inside one request or response is a
plain noun in that request's or response's package. No class gets a `Dto` suffix like it is usually done in Spring framework.

## `persistence` — the database layer

| Package       | Contains                                                                                                                                                                                                                                          |
|---------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `table/`      | Exposed schema objects (`object CollectionsTable : Table("collections")`), grouped into one file per aggregate. The object is named after its SQL table exactly: `ValidatedTasksTable` for `validated_tasks`, `TaskInstancesTable` for `task_instances`. |
| `entity/`     | A row (or a join) **as it is stored**: raw foreign keys (`owner_id`), stored formats (a status string), DB-only flags (`is_preset`), audit columns.                                                                                               |
| `repository/` | Data access, one `<Noun>Repository` per aggregate, built on `DatabaseRepository`.                                                                                                                                                                 |
| (root)        | `DatabaseFactory` (connection, schema setup), `SearchFilterSerializer`, `ownedWithin` (the owner-scope `WHERE` fragment), `Page` (the limit/offset window of a query), etc.                                                                       |

### When to create an entity

Only when the stored shape differs from the class the service passes on. Examples: the row
carries `owner_id` while the API shows `ownerEmail`; one row backs two different API views; the data
is assembled from several tables. When a row maps one-to-one to an existing domain class (a task
instance, a project's setup commands), the repository returns that domain class and no entity
exists.

### What a repository may return and accept

Entities or domain classes. Never a `request` or `response` class: the service converts between the
HTTP classes and what the repository works with. This keeps the database layer independent of the
HTTP contract, so either can change without the other.

## Other packages

| Package     | Contains                                                                               |
|-------------|----------------------------------------------------------------------------------------|
| `api/`      | Ktor routes and plugins; translates HTTP to service calls and back                     |
| `auth/`     | Authentication plugin, caller identity, and `OwnerScope` (whose rows a caller may see) |
| `service/`  | Orchestration logic; the only layer that talks to both repositories and TeamCity       |
| `teamcity/` | TeamCity REST API client (interface + impl + no-op)                                    |
