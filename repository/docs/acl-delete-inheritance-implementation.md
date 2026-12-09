# Technical Implementation Notes: Strict `DELETE` Inheritance and Repository Migration

**Related issues:** `BISERVER-15497`, `PPUC-890`, `PPUC-891`, `PDI-10281`  
**Companion proposal:** [acl-delete-inheritance-proposal.md](acl-delete-inheritance-proposal.md)  
**Intended audience:** Platform engineers reviewing the prototype, developers completing the remaining rollout tasks, and QA/operations engineers validating upgrade and migration behavior.

---

## Summary

This document explains **how** and **why** the Option A prototype is implemented in `pentaho-platform` and lists **everything still missing** before production release.

- **What is implemented:**
  - `PentahoEntryCollector` scopes the `PDI-10281` `jcr:removeNode` injection to internal non-access-controlled JCR subnodes (`!firstAccessControlledNode.isSame(node)`) and fixes the premature `break;` bug when repository metadata `/pentaho/pho:metadata/pho:strictDeleteInheritance` is `true`.
  - `DefaultBackingRepositoryLifecycleManager` stamps `strictDeleteInheritance = true` automatically when creating a brand-new repository (`systemTenant != null`).
  - `AclDeleteInheritanceMigrationLifecycleManager` provides a four-mode (`off`, `dry-run`, `convert`, `adopt`) one-time, one-way startup migration for existing repositories, with lazy `IUserRoleListService` role resolution and report/conflict logging.
  - Unit tests cover the collector, all four migration modes, role membership checks, and report generation.
- **What is still missing before release:**
  - Fixing `PPUC-891` and completing the platform/plugin `WRITE` vs. `DELETE` audit (including CTools).
  - Zip export/import compatibility (`exportManifest.xml` marker and importer handling).
  - Two additional parent-conflict edge cases in the converter (parent folder owner Magic ACE, and `ROLE` on child folder vs. `USER` on parent folder).
  - Real-Jackrabbit integration tests, cluster-wide cache invalidation (or documented rolling-restart requirement), large-repository transaction batching, and `pentaho.xml` default configuration/documentation.

---

## 1. Component Map and Execution Flow

### Modified and Added Files

| File                                                                                                                         | Role                                                                                                     |
| ---------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| `repository/.../jackrabbit/core/security/authorization/acl/PentahoEntryCollector.java`                                       | Reads repo metadata lazily; enforces legacy vs. strict `jcr:removeNode` injection.                       |
| `repository/.../platform/repository2/unified/lifecycle/DefaultBackingRepositoryLifecycleManager.java`                        | Stamps `strictDeleteInheritance = true` on brand-new repository creation.                                |
| `repository/.../platform/repository2/unified/lifecycle/AclDeleteInheritanceMigrationLifecycleManager.java`                   | Runs one-time `off` / `dry-run` / `convert` / `adopt` startup migration on existing repositories.        |
| `assemblies/.../pentaho-solutions/system/repository.spring.xml`                                                              | Registers `aclDeleteInheritanceMigrationLifecycleManager` in `backingRepositoryLifecycleManager`.        |
| `repository/src/test/.../PentahoEntryCollectorTest.java`                                                                     | Unit tests for repo-metadata caching, legacy vs. strict anchor, and multi-ACE `break;` fix.              |
| `repository/src/test/.../AclDeleteInheritanceMigrationLifecycleManagerTest.java`                                             | Unit tests for all four modes, `IUserRoleListService` resolution, conflicts, and report output.          |

### Startup and Runtime Execution Flow

```text
Server Boot
  │
  ▼
DelegatingBackingRepositoryLifecycleManager.startup()
  │
  ├─ 1. DefaultBackingRepositoryLifecycleManager.startup()
  │       └─ tenantMgr.createTenant(null, "pentaho", ...)
  │            ├─ Returns non-null (BRAND-NEW REPOSITORY)
  │            │    ├─ addMetadataToRepository("strictDeleteInheritance")
  │            │    └─ PentahoEntryCollector.invalidateStrictDeleteInheritanceCache()
  │            └─ Returns null (EXISTING REPOSITORY) → no metadata change
  │
  ├─ 2..5. defaultUser / metadata / mondrian / executePermission lifecycle managers
  │
  └─ 6. AclDeleteInheritanceMigrationLifecycleManager.startup()
          ├─ doesMetadataExists("strictDeleteInheritance") == true? → return (already strict)
          └─ Resolve mode (system property > pentaho.xml > default "off")
               ├─ OFF     → return (stay legacy)
               ├─ ADOPT   → stamp metadata + invalidate cache (no ACL edits)
               ├─ DRY_RUN → scan folders → write report log (no ACL edits, no stamp)
               └─ CONVERT → scan & update non-conflicting folder ACLs → log conflicts
                            → stamp metadata + invalidate cache

Runtime ACL Evaluation (every JCR access check)
  │
  ▼
PentahoEntryCollector.getEntries(node)
  ├─ findAccessControlledNode(node)       → firstAccessControlledNode
  ├─ findNonInheritingNode(...)           → nonInheritingNode (effective ACL source)
  └─ maybeInjectRemoveNodePrivilege(node, firstAccessControlledNode, nonInheritingNode, acl)
       ├─ useStrictDeleteInheritance()    → reads /pentaho/pho:metadata/pho:strictDeleteInheritance
       │                                    via systemSession (cached with epoch invalidation)
       ├─ Strict mode: anchor = firstAccessControlledNode
       │               injects jcr:removeNode ONLY when !anchor.isSame(node) (internal subnodes)
       │               loops over ALL matching ACEs
       └─ Legacy mode: anchor = nonInheritingNode
                       injects jcr:removeNode on all inheriting files/folders + subnodes
                       stops after first match (historical break;)
```

---

## 2. Implementation Details and Design Rationale

### 2.1 `PentahoEntryCollector`: Injection Anchor and the `break;` Fix

**Why `!firstAccessControlledNode.isSame(node)` works:**  
In Pentaho's JCR tree, every repository file and folder (`pho:pentahoFile`, `pho:pentahoFolder`) carries the `rep:AccessControllable` mixin, even when its ACL is set to inherit (`isEntriesInheriting = true`). Therefore, for any repository file or folder, `findAccessControlledNode(node)` returns `node` itself (`firstAccessControlledNode.isSame(node) == true`). By contrast, internal JCR child nodes of a file — such as a `.ktr` transformation's `jcr:content/steps/step_1` — are **not** access-controlled, so `findAccessControlledNode(node)` walks up to the owning file node (`firstAccessControlledNode.isSame(node) == false`).

Anchoring the `jcr:removeNode` injection on `firstAccessControlledNode` instead of `nonInheritingNode`:
- Preserves the `PDI-10281` fix so users with `WRITE` (and no `DELETE`) can still save `.ktr` / `.kjb` files whose internal JCR subnodes are deleted and recreated during updates.
- Stops injecting `jcr:removeNode` onto inheriting repository files and folders, restoring standard JCR semantics where `WRITE` (`jcr:removeChildNodes`) does not grant `DELETE` (`jcr:removeNode`).

**Why `break;` is removed only in strict mode:**  
The original loop contained an unconditional `break;` after modifying the first ACE with `jcr:removeChildNodes` and without `jcr:removeNode`. If a folder had two `WRITE`-only ACEs (for example, `RoleA` and `RoleB`), only the first received `jcr:removeNode`, causing `.ktr` saves to fail for the second principal. Strict mode removes the `break;` so all matching ACEs receive `jcr:removeNode` on internal subnodes. Legacy mode retains the `break;` so existing repositories see zero behavioral drift until migrated.

### 2.2 Persisted Repository Metadata as Runtime Source of Truth

**Why store the switch in JCR metadata (`/pentaho/pho:metadata/pho:strictDeleteInheritance`) rather than a runtime config flag:**

| Approach                       | Cluster consistency                                    | Upgrade / config-reset safety                                 | Rollback risk                                    |
| ------------------------------ | ------------------------------------------------------ | ------------------------------------------------------------- | ------------------------------------------------ |
| Runtime config flag            | Every node must have identical config files.           | Resetting `pentaho.xml` silently reverts a migrated repo.     | Easy to accidentally flip back to legacy mode.   |
| `repository.xml` `<Param>`     | Ignored on existing repos (copied to `workspace.xml`). | Editing `repository.xml` has no effect after initial boot.    | High confusion for administrators.               |
| **JCR metadata on `/pentaho`** | **All nodes sharing the JCR store see the same bit.**  | **Persists across upgrades and config resets automatically.** | **Enforces the intended one-way transition.**    |

**Why there is no chicken-and-egg problem during bootstrap:**
1. `PentahoEntryCollector` accesses JCR through Jackrabbit's `systemSession`, which bypasses ACL evaluation (the same session already used to read `rep:policy` and `AclMetadata`). Reading `/pentaho/pho:metadata` therefore never triggers recursive `getEntries(...)` calls.
2. During early repository initialization (before `/pentaho` exists), `readStrictDeleteInheritanceFromRepository()` returns `null`. `useStrictDeleteInheritance()` returns `false` **without caching** `null`, so once `DefaultBackingRepositoryLifecycleManager` creates `/pentaho` and stamps the property, the next call reads `true` and caches it.
3. Once `/pentaho` exists, the boolean is cached per `PentahoEntryCollector` instance alongside a static `volatile int strictDeleteInheritanceCacheEpoch`. When `DefaultBackingRepositoryLifecycleManager` or `AclDeleteInheritanceMigrationLifecycleManager` stamps the property, calling `PentahoEntryCollector.invalidateStrictDeleteInheritanceCache()` increments the epoch so all collectors in the JVM re-read on the next check with no hot-path JCR I/O afterward.

### 2.3 Brand-New Installations vs. Upgrades

`DefaultBackingRepositoryLifecycleManager.startup()` calls `tenantMgr.createTenant(null, "pentaho", ...)`. That method returns a non-null `ITenant` **only** when the `/pentaho` system tenant is newly created; on every subsequent boot of an existing repository it returns `null`.

Stamping `strictDeleteInheritance = true` inside `if (systemTenant != null)` gives clean separation:
- **Brand-new repositories** start immediately in strict mode with no conversion pass.
- **Upgraded repositories** do not enter that branch, lack the metadata property, and stay in legacy mode until an administrator opts in via `AclDeleteInheritanceMigrationLifecycleManager`.

### 2.4 Four-Mode One-Time Migration Lifecycle Manager

**Why four modes instead of a boolean flag:**  
Existing installations fall into two different camps:
- Sites that intentionally relied on folder `WRITE` granting child deletion and want to preserve existing effective permissions while transitioning (`dry-run` → review report → `convert`).
- Sites that never wanted `WRITE` to imply `DELETE` (the `BISERVER-15497` / `PPUC-890` reporters) and would view propagating explicit `DELETE` onto folders as counterproductive (`adopt`).

**Configuration precedence:**
1. JVM system property `-Dpentaho.repository.strictDeleteInheritanceMigration=<mode>` (checked first so operators can run a one-off `dry-run`, `convert`, or `adopt` without editing `pentaho.xml`).
2. `pentaho.xml` setting `<strict-delete-inheritance-migration><mode></strict-delete-inheritance-migration>`.
3. Default: `off`.

**Why the converter only inspects explicit-ACL folders (`isEntriesInheriting == false`):**  
An inheriting folder has no effective ACEs of its own; its effective ACL comes from its nearest non-inheriting ancestor. Modifying only explicit-ACL folders avoids breaking inheritance on child folders and keeps the ACL tree clean.

**Why `.trash` is skipped:**  
Trash folders hold soft-deleted items under user-specific `.trash` subtrees and are managed by repository trash logic rather than user-facing folder ACLs.

**Why `IUserRoleListService` is resolved lazily via `PentahoSystem.get(...)`:**  
`AclDeleteInheritanceMigrationLifecycleManager` is instantiated in `repository.spring.xml` as part of the JCR repository bootstrap chain. `userRoleListService` is defined in `applicationContext-pentaho-security-jackrabbit.xml` and depends on the JCR repository itself. Constructor-injecting `userRoleListService` into `repository.spring.xml` would create a Spring circular dependency. Resolving it lazily inside `startup()` via `PentahoSystem.get(IUserRoleListService.class)` works for both local JCR security and external providers (LDAP, Active Directory, SAML/OAuth-backed role services), while a setter override keeps unit testing simple.

**Why user-role lookups are cached and fail closed:**
- External providers (LDAP/AD) may incur network latency per call. `userRolesCache` caches `tenantId|username → Set<String>` for the duration of a single migration run.
- If `IUserRoleListService` is unavailable or throws an exception (e.g., deleted/stale user or temporarily unreachable directory), `lookupUserRoles(...)` returns `null` and `checkParentWriteConflict(...)` logs a `CONFLICT_SKIPPED` entry rather than adding `DELETE`. Failing closed prevents silent privilege escalation (granting folder self-deletion) on uncertain memberships.

### 2.5 Parent-Conflict Edge Cases: Why No Exact Equivalent Exists

**Governing rule:** In JCR, deleting a folder `F` requires two privileges simultaneously: `jcr:removeChildNodes` (`WRITE`) on `F`'s parent `P`, **and** `jcr:removeNode` (`DELETE`) on `F` itself. Under legacy rules, an explicit `WRITE`-only ACE on `F` let a user delete inheriting files inside `F` while still blocking deletion of `F` itself (because `F` had no `DELETE`). Under Option A, preserving child deletion requires adding `DELETE` to `F` — which **has no exact equivalent** whenever any affected user already holds `WRITE` (`jcr:removeChildNodes`) on `P`:
- **Add `DELETE` to `F`:** the user keeps child deletion inside `F`, **but gains the ability to delete `F` itself** (privilege escalation).
- **Omit `DELETE` on `F`:** `F` stays protected, **but the user loses the ability to delete other users' inheriting files inside `F`**.

Beyond the straightforward case (same principal has `WRITE` on both `P` and `F`), three indirect edge cases trigger this exact same conflict. In all three diagrams below, assume `Alice` belongs to `ROLE Analysts` and `report.prpti` is owned by `Bob`.

#### Edge Case 1: `USER` on `F`, `ROLE` on `P` *(handled in prototype via `IUserRoleListService`)*

```text
/public/Parent (P)          [explicit ACL: ROLE Analysts = WRITE]
  └── Subfolder (F)         [explicit ACL: USER Alice    = WRITE (no DELETE)]
        └── report.prpti    [inherits from F, owner = Bob]
```

- **Legacy:** `Alice` can delete `report.prpti`, cannot delete `F`.
- **If `DELETE` is added to `USER Alice` on `F`:** `Alice` gets `jcr:removeChildNodes` on `P` (via `ROLE Analysts`) + `jcr:removeNode` on `F` (via `USER Alice`) → `Alice` can now **delete `F` itself**.

#### Edge Case 2: `ROLE` on `F`, `USER` on `P` *(not yet handled in prototype)*

```text
/public/Parent (P)          [explicit ACL: USER Alice    = WRITE]
  └── Subfolder (F)         [explicit ACL: ROLE Analysts = WRITE (no DELETE)]
        └── report.prpti    [inherits from F, owner = Bob]
```

- **Legacy:** `Alice` (and other `Analysts`) can delete `report.prpti`, cannot delete `F`.
- **If `DELETE` is added to `ROLE Analysts` on `F`:** `Alice` gets `jcr:removeChildNodes` on `P` (via `USER Alice`) + `jcr:removeNode` on `F` (via `ROLE Analysts`) → `Alice` can now **delete `F` itself**.

#### Edge Case 3: Parent `P` Owner Magic ACE *(not yet handled in prototype)*

```text
/public/Parent (P)          [owner = Alice; explicit ACL: ROLE Authenticated = READ (no WRITE ACE)]
  └── Subfolder (F)         [owner = Admin; explicit ACL: USER Alice (or ROLE Analysts) = WRITE (no DELETE)]
        └── report.prpti    [inherits from F, owner = Bob]
```

- **Legacy:** `Alice` owns `P` (so the owner Magic ACE implicitly grants her `jcr:all`, including `jcr:removeChildNodes`, on `P` even with no explicit `WRITE` ACE), but she cannot delete `F` because `F` has no `DELETE`.
- **If `DELETE` is added to `Alice` (or `ROLE Analysts`) on `F`:** `Alice` combines `jcr:removeChildNodes` on `P` (via owner Magic ACE) + `jcr:removeNode` on `F` → `Alice` can now **delete `F` itself**.

### 2.6 Spring Bean Ordering

In `repository.spring.xml`, `aclDeleteInheritanceMigrationLifecycleManager` is placed **last** in `backingRepositoryLifecycleManager`'s list — after `defaultBackingRepositoryLifecycleManager` (which creates `/pentaho` and stamps new repos) and `executePermissionRepositoryLifecycleManager`. This guarantees that:
- Brand-new repositories already have `strictDeleteInheritance = true` stamped before the migration manager runs, so the migration manager exits immediately.
- All standard repository folders and privileges exist before any migration scan begins.

### 2.7 Current Unit Test Coverage

| Test Class                                           | Covered Scenarios                                                                                                                               |
| ---------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| `PentahoEntryCollectorTest`                          | Repo metadata absent/false/true; uncached bootstrap before `/pentaho` exists; cache epoch invalidation; legacy vs. strict anchor on inheriting files and `.ktr` internal subnodes; multi-ACE `break;` fix in strict mode. |
| `AclDeleteInheritanceMigrationLifecycleManagerTest`  | Mode parsing (`off`, `dry-run`, `convert`, `adopt`, invalid); already-migrated short-circuit; `adopt` stamping without ACL edits; `dry-run` report without writes/stamping; lossless `WRITE` → `WRITE + DELETE` conversion; direct parent-`WRITE` conflict; `USER` vs. parent `ROLE` conflict/non-conflict/unavailable fallback via `IUserRoleListService`; skipping inheriting and `.trash` folders. |
| Existing ACL test suites (`PentahoACLProviderTest`, `PentahoCompiledPermissionsImplTest`, `MagicAceDefinitionTest`) | Regression verified (19/19 tests passing across all five classes).                                                                             |

---

## 3. What Is Still Missing Before Production Rollout

The prototype proves the core mechanism and migration shape, but the following concrete items must be completed before shipping to customers.

| # | Missing Item                                         | Concrete Consequence if Omitted                                                                                  | Required Action                                                                                                   |
| - | ---------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| 1 | **Fix `PPUC-891` and complete `WRITE`/`DELETE` audit** | Users with `WRITE` (and no `DELETE`) cannot edit/save PIR reports (`controller.js` checks `canWrite && canDelete`) and may hit similar hidden checks in other plugins. | Fix `PPUC-891` first; audit `/canAccess`, `/canAccessMap`, `/pathsAccessList`, and `hasAccess(...)` across `pentaho-platform`, PIR, Analyzer, Dashboards, Scheduler, PDI, and **CTools** (`CDF`, `CDE`, `CDA`, `CGG`, `CPF`, `Sparkl`/`AppBuilder`). |
| 2 | **Zip export / import compatibility (`exportManifest.xml`)** | Importing a zip exported from a legacy server into a strict server will apply legacy folder ACLs (`WRITE` without `DELETE`) silently, with no way for operators to opt into converting imported ACLs or see a mismatch warning. | Stamp `strictDeleteInheritance="true"` on `ExportManifestDto` on export from strict repos. On import (`applyAclPermissions=true`), compare manifest vs. target repo metadata (not startup flag). Add `legacyAclImportMode` (`adopt` default, or `convert`) with precedence: per-import request param (`REST`/`import-export.sh`) > `-Dpentaho.repository.legacyAclImportMode` > `pentaho.xml` `<legacy-acl-import-mode>` > `adopt`. Default `adopt` (least privilege + mismatch warning); `convert` reuses parent-conflict logic and logs conflicts. Also log warning on reverse mismatch (strict zip → legacy repo). |
| 3 | **Two remaining parent-conflict edge cases in converter** | Edge Cases 2 (`ROLE` on `F` vs. `USER` on `P`) and 3 (parent `P` owner Magic ACE) in [Section 2.5](#25-parent-conflict-edge-cases-why-no-exact-equivalent-exists) are not yet checked, so `convert` could escalate `Alice` to delete folder `F` itself. | Extend `checkParentWriteConflict(...)` to check `parentAcl.getOwner()` and to check `ROLE` ACEs on `F` against `USER` `WRITE`/`ALL` ACEs on `P` (using `lookupUserRoles` on the parent's `USER` SIDs). |
| 4 | **Multi-node cluster cache invalidation**            | `PentahoEntryCollector.invalidateStrictDeleteInheritanceCache()` only updates the local JVM's static epoch. Another already-running cluster node would keep serving its cached `false` value until restarted. | Either register a Jackrabbit JCR `EventListener` on `/pentaho/pho:metadata` to invalidate the local cache on property changes, or document a rolling-restart requirement after running `convert`/`adopt` in a cluster. |
| 5 | **Large-repository transaction batching**            | `runMigration(...)` wraps the entire repository traversal and `session.save()` in one `TransactionTemplate` call. Very large repositories (tens of thousands of folders) may hit transaction timeouts or high JCR transient memory. | Batch `session.save()` every N updated folders (e.g., 200–500) or process per top-level tenant/subtree transaction, ensuring `addMetadataToRepository(...)` runs only after all batches succeed. |
| 6 | **End-to-end JCR integration tests**                 | Unit tests mock JCR nodes and `JcrRepositoryFileAclUtils`. Real Jackrabbit behavior — especially `RepositoryFileSid` tenanted/untenanted name formatting against `IUserRoleListService`, `.ktr` `jcr:content` subnode saves, and `DefaultBackingRepositoryLifecycleManager` boot ordering — is not yet integration-tested. | Add JCR-backed integration tests covering: fresh repo boot (`strictDeleteInheritance = true`), upgraded repo (`off` → `dry-run` → `convert` / `adopt`), `.ktr` save by `WRITE`-only non-owner, and real `IUserRoleListService` role matching. |
| 7 | **Configuration surface and operator documentation** | Administrators have no visible setting in `pentaho.xml` and no documented upgrade procedure explaining `dry-run`, conflict review, `convert`, and `adopt`. | Add commented `<strict-delete-inheritance-migration>off</strict-delete-inheritance-migration>` to `pentaho.xml` in `assemblies/pentaho-solutions`, and publish an upgrade/migration runbook. |
