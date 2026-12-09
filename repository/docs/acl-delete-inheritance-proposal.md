# Proposal: Re-aligning Pentaho Repository `DELETE` Inheritance with Standard JCR

**Audience:** Pentaho Platform engineering, product management, and support teams reviewing [BISERVER-15497](https://pentaho-eng.atlassian.net/jira/browse/BISERVER-15497), [PPUC-890](https://pentaho-eng.atlassian.net/jira/browse/PPUC-890), and [PPUC-891](https://pentaho-eng.atlassian.net/jira/browse/PPUC-891).

**Purpose:** Decide whether to keep Pentaho's legacy inherited-`WRITE`-implies-`DELETE` behavior, re-align repository ACL evaluation with standard JCR semantics behind an opt-in flag and one-time migration (Option A), or introduce a new separate child-deletion permission (Option B).

**Related documentation:** [Pentaho Repository Permission Model](./repository-permission-model.md) (detailed reference on layers, JCR privilege mappings, and Magic ACEs) | [Technical Implementation Notes](./acl-delete-inheritance-implementation.md) (design rationale, execution flow, and remaining gaps).

---

## Executive Summary

**Recommendation:** Adopt **Option A** in three coordinated steps:

1. **Fix `PPUC-891` unconditionally** (Interactive Reporting wrongly requires `DELETE` in addition to `WRITE` to edit/save) and audit other plugins and platform endpoints for similar `WRITE`/`DELETE` conflations.
2. **Introduce an opt-in feature flag** in `PentahoEntryCollector.getEntries()` that restricts implicit `jcr:removeNode` (`DELETE`) injection to a file's internal, non-access-controlled JCR content subnodes (such as a `.ktr` transformation's `jcr:content/...` tree) rather than all inheriting child files and folders. Also fix the pre-existing `break;` bug in that loop.
3. **Provide a one-time, one-way repository permissions conversion** (for example, via an `IBackingRepositoryLifecycleManager` triggered when the flag is enabled on an existing repository) that updates explicit folder ACLs to preserve prior effective permissions wherever an exact equivalent exists, and writes any non-equivalent exceptions to a dedicated log file for administrator review.

**Core conceptual shift:** Under Option A, inherited and explicit ACLs always produce identical effective permissions, matching standard JCR:
- `WRITE` on a folder allows creating items, editing items, and deleting **your own** items (via the owner Magic ACE).
- `DELETE` additionally allows deleting **other users' items**.

**Important exception:** Option A cannot express one nested pattern without adding a new permission: granting a user `WRITE` on a parent folder `P` (so they can manage siblings beside `F`) **and** letting them delete other users' files inside `F`, while still preventing them from deleting `F` itself. When `P` is `READ`-only (the common case in `BISERVER-15497` and `PPUC-890`), `F` remains protected from deletion under Option A because deleting `F` requires `WRITE` on `P`.

**Alternative considered:** **Option B** (introducing a dedicated `DELETE_CHILDREN` permission, similar to Windows NTFS) resolves that nested exception and enables a 100% lossless migration, but requires high-risk changes across the permission enum, JCR privilege mapping, REST APIs, and Share UI. Because Option A is a prerequisite for Option B, adopting Option A does not foreclose Option B in the future.

**Open questions:**
- Exact configuration location for the opt-in flag (`pentaho.xml`, `jcr/config.yaml`, or system property — noting `repository.xml` alone is insufficient for existing workspaces).
- Scope of the plugin/UI audit (`pentaho-analyzer`, `pentaho-platform-plugin-dashboards`, `pentaho-scheduler-plugin`, `user-console`, PDI).
- Whether new installations in a future major release should default the flag to enabled.

---

## 1. The Customer Problem and Use Case

### Background

Three escalated issues expose the same underlying friction:

- **BISERVER-15497:** A non-admin user granted `READ + WRITE` (without `DELETE`) on `/public/DASH` can delete an inheriting subfolder `/public/DASH/test`.
- **PPUC-890:** A non-admin user granted `READ + WRITE` (without `DELETE`) on `/public/Test/Write` sees **Cut** and **Move to Trash** enabled on an inheriting file (`Inherited.prpti`), while those actions are disabled on an explicitly configured file (`Explicit.prpti`) with the exact same `READ + WRITE` ACL.
- **PPUC-891:** On `Explicit.prpti` (explicit `READ + WRITE`, no `DELETE`), opening the report via **Edit** in Interactive Reporting drops the editor into View mode and disables **Save** and **Save As**, even though `WRITE` is granted.

Together, `PPUC-890` and `PPUC-891` make **"Edit without Delete"** impossible to configure in Interactive Reporting.

### Folder and Permission Structure (`PPUC-890` / `PPUC-891`)

Consider a non-admin user `U` who holds:
- **System RBAC permissions:** `Read Content`, `Create Content` (not `Administer Security`).
- **Repository ACL role:** `R`.
- **Ownership:** `U` is not the owner of any folder or file below (all were created by an administrator).

```text
/public                                  (Authenticated: READ)
 └── Test/                               (ACL: R = READ | inherit = OFF)
      └── Write/                         (ACL: R = READ + WRITE [no DELETE] | inherit = OFF)
           │
           ├── Inherited.prpti           (ACL: none — inherit = ON -> resolves to Write/)
           │     Effective permissions for U:
           │       • READ + WRITE        (inherited from Write/)
           │       • DELETE              (INJECTED by PentahoEntryCollector)
           │     Observed behavior:
           │       • Cut / Move to Trash: ENABLED   <- PPUC-890 (unwanted DELETE)
           │       • PIR Edit / Save:     ENABLED   (canWrite && canDelete == true)
           │
           └── Explicit.prpti            (ACL: R = READ + WRITE [no DELETE] | inherit = OFF)
                 Effective permissions for U:
                   • READ + WRITE        (own explicit ACL)
                   • NO DELETE           (injection does not fire)
                 Observed behavior:
                   • Cut / Move to Trash: DISABLED  (expected)
                   • PIR Edit / Save:     DISABLED  <- PPUC-891 (canWrite && canDelete == false)
```

**Key anomaly (verified fact):** Assigning `{READ, WRITE}` via inheritance yields effective permissions `{READ, WRITE, DELETE}`, whereas assigning the exact same `{READ, WRITE}` explicitly on the file yields `{READ, WRITE}`. Inheritance amplifies permissions beyond what the inherited ACE grants.

---

## 2. Origin of the Current `DELETE` Injection Rule

### Historical Root Cause (`PDI-10281`, August 2013)

The implicit `DELETE` behavior was not designed as a folder-permission model. Git history (`pentaho-platform` commit `c1a0af36bd`, fixing `PDI-10281`: *"Cannot edit a transformation stored in DI Server without DELETE permission"*) shows it was introduced as a targeted workaround for saving PDI transformations (`.ktr`) and jobs (`.kjb`) stored in JCR.

Unlike most Pentaho files (`.prpti`, `.xanalyzer`, PDFs), which are stored via `SimpleRepositoryFileData` as a single binary blob under `jcr:content/jcr:data`, PDI transformations and jobs are stored via `NodeRepositoryFileData` as an **exploded JCR node graph** under `jcr:content`:

```text
/public/Write_Only.ktr                       <- access-controlled file node (has rep:policy)
 └── jcr:content                             <- NOT access-controlled (internal content)
      └── pho:transformation
           ├── pho:steps
           │    └── pho:Tableinput_1.kst
           │         └── pho:ATTRIBUTE_GROUPS  <- removed and recreated on save
           └── pho:hops / ...
```

When a user edits and saves `Write_Only.ktr`, `JcrRepositoryFileDao.internalUpdateFile()` removes and recreates internal subnodes under `jcr:content/...`. Jackrabbit requires `jcr:removeNode` on every removed node. Because those internal subnodes are not repository files and have no ACL of their own, they inherit from `Write_Only.ktr`. A user with `WRITE` only (which maps to `jcr:removeChildNodes`, not `jcr:removeNode`) received an `AccessDeniedException` on `.../pho:ATTRIBUTE_GROUPS`.

### What Was Implemented in `PentahoEntryCollector.getEntries()`

To fix `PDI-10281`, the following block was added to `PentahoEntryCollector.getEntries(NodeImpl node)` (lines 168–190):

```java
// firstAccessControlledNode = nearest node with rep:policy
// currentNode               = nearest node with rep:policy AND isEntriesInheriting == false
if ( !currentNode.isSame( node ) ) {
  Privilege removeNodePrivilege =
      systemSession.getAccessControlManager().privilegeFromName( Privilege.JCR_REMOVE_NODE );
  Privilege removeChildNodesPrivilege =
      systemSession.getAccessControlManager().privilegeFromName( Privilege.JCR_REMOVE_CHILD_NODES );

  for ( AccessControlEntry entry : acl.getEntries() ) {
    Privilege[] expandedPrivileges = JcrRepositoryFileAclUtils.expandPrivileges( entry.getPrivileges(), false );
    if ( ArrayUtils.contains( expandedPrivileges, removeChildNodesPrivilege )
        && !ArrayUtils.contains( expandedPrivileges, removeNodePrivilege ) ) {
      if ( !acl.addAccessControlEntry( entry.getPrincipal(), new Privilege[] { removeNodePrivilege } ) ) {
        throw new RuntimeException();
      }
      break;
    }
  }
}
```

This implementation has two defects:

1. **Overbroad condition (`!currentNode.isSame(node)`):** It does not distinguish between a file's internal JCR content subnodes (`jcr:content/...`) and separate inheriting repository files or subfolders. Whenever a folder has an explicit `WRITE` ACE, every inheriting file and subfolder at any depth beneath it receives `jcr:removeNode` (`DELETE`).
2. **Premature `break;` in the ACE loop:** The loop stops after modifying the **first** ACE that has `jcr:removeChildNodes` without `jcr:removeNode`. If two roles or users hold `WRITE` on the same folder, only the first matching ACE receives the injected `jcr:removeNode` privilege — further confirming this block was a quick workaround rather than an intentional permission model.

---

## 3. Why the Current Model Is Difficult to Defend

Comparing Pentaho's current behavior against mainstream permission systems highlights why administrators and customers find it surprising and restrictive:

| System              | Inherited vs. Explicit Same ACE | How Child Deletion Works                                                                                       |
| ------------------- | ------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| **Unix / POSIX**    | No dynamic runtime inheritance  | Directory `w+x` unlinks **direct** children only (not recursive); sticky bit (`+t`) restricts unlink to owner. |
| **Windows NTFS**    | Identical effective rights      | Separate `Delete` and `Delete subfolders and files` bits; inherited ACEs never add ungranted permissions.      |
| **Standard JCR**    | Identical effective rights      | Requires `jcr:removeChildNodes` on parent **and** `jcr:removeNode` on target; inheritance adds no privileges.  |
| **Cloud Drives/S3** | Identical effective rights      | Inherited role or policy grants the exact same permissions as a directly assigned one.                         |
| **Pentaho (today)** | **Amplified on inheritance**    | Inheriting `WRITE` silently adds `DELETE` recursively; explicit `WRITE` does not (and `break;` makes it inconsistent across multiple ACEs). |

Three practical consequences follow:

1. **Inconsistent semantics:** The same `{READ, WRITE}` ACL behaves differently depending solely on whether it is inherited or explicit.
2. **No folder-level "Edit without Delete" or sticky-bit pattern:** Granting `WRITE` on a shared folder automatically allows every user to delete other users' files and subfolders at any depth.
3. **Unintuitive `DELETE` checkbox:** Because the Share UI enforces `ALL ⊃ DELETE ⊃ WRITE ⊃ READ`, `DELETE` on an explicit folder appears to govern deletion inside that folder — yet `WRITE` alone already grants recursive child deletion, leaving `DELETE` to affect only deletion of the folder itself.

---

## 4. Proposed Solution (Option A): Re-align with Standard JCR

### 4.1 Targeted Fix in `PentahoEntryCollector.getEntries()`

`PentahoEntryCollector.getEntries()` already resolves two distinct nodes before the injection block:

- `firstAccessControlledNode`: the nearest node with a `rep:policy` child. Every repository **file** and **folder** has a `rep:policy` node (even when `isEntriesInheriting == true`, to store `AclMetadata`), so `firstAccessControlledNode.isSame(node)` is **`true`** for all repository files and folders.
- For an **internal content subnode** (such as `/public/Write_Only.ktr/jcr:content/pho:transformation/.../pho:ATTRIBUTE_GROUPS`), `rep:policy` does not exist on the subnode; `findAccessControlledNode(node)` walks up to `Write_Only.ktr`, so `firstAccessControlledNode.isSame(node)` is **`false`**.

Switching the condition under a feature flag — and removing the `break;` — restricts the `PDI-10281` workaround to its actual intended scope:

```java
// Legacy mode (default on upgrades): injects jcr:removeNode on all inheriting files, folders, and internal subnodes
// Strict mode (opt-in flag enabled): injects jcr:removeNode ONLY on internal non-access-controlled subnodes
boolean shouldInjectRemoveNode = strictDeleteInheritance
    ? !firstAccessControlledNode.isSame( node )
    : !currentNode.isSame( node );
```

### 4.2 Resulting Semantics Under Option A

With `strictDeleteInheritance = true`, Pentaho aligns directly with standard JCR (`DefaultPermissionConversionHelper` already maps `WRITE` to `jcr:removeChildNodes` and `DELETE` to `jcr:removeNode`):

| Scenario (user `U` is non-admin)                                    | Can create / edit? | Can delete own files? | Can delete others' files? | Can delete folder `F` itself? |
| ------------------------------------------------------------------- | ------------------ | --------------------- | ------------------------- | ----------------------------- |
| `F` = `READ + WRITE` (no `DELETE`); children inherit                | Yes                | **Yes** (owner Magic ACE grants `jcr:all`) | **No**               | No                            |
| `F` = `READ + WRITE + DELETE`; `F`'s parent = `READ`; children inherit | Yes             | Yes                   | **Yes** (inherited `DELETE`) | **No** (no `WRITE` on parent) |
| `F` = `READ + WRITE + DELETE`; `F`'s parent = `WRITE`; children inherit | Yes            | Yes                   | **Yes**                   | **Yes**                       |
| `Explicit.prpti` = `READ + WRITE` (no `DELETE`, inherit OFF)        | Yes (after `PPUC-891` fix) | Yes if owner  | No                        | N/A                           |
| `Write_Only.ktr` = `READ + WRITE` (no `DELETE`, explicit or inherited) | **Yes** (`jcr:content/...` still gets `jcr:removeNode`) | Yes if owner | No   | N/A                           |

This gives a clear, intuitive rule for administrators:
- **`WRITE`** = create, edit, and delete **your own** content (also satisfies the Unix sticky-bit use case).
- **`DELETE`** = also delete **other users'** content.
- **Inherited vs. explicit ACLs** always produce identical effective permissions.

---

## 5. Prerequisite: Platform and Plugin `WRITE` / `DELETE` Audit

Because `PentahoEntryCollector` has injected `DELETE` on inheriting `WRITE` nodes since 2013, downstream UI and plugin code may have inadvertently come to depend on `WRITE` implying `DELETE`.

### Confirmed Example: `PPUC-891` (Interactive Reporting)

In `pentaho-platform-plugin-interactive-reporting` (`web/src/main/javascript/pir/pir/controller.js`, introduced in `BACKLOG-39812` in Feb 2024):
- For saved reports, `controller.js` calls `/api/repo/files/{path}/canAccessMap` with `permissions: "1|2"` (`WRITE` and `DELETE`).
- `canWriteAndDeleteFile()` returns `canDelete && canWrite`, requiring **both** `WRITE` and `DELETE` to remain in Edit mode and enable **Save** / **Save As**.
- This bug was masked on inheriting files solely because `PentahoEntryCollector` implicitly granted `DELETE`.

**Required action:** Fix `PPUC-891` unconditionally (editing/saving a report requires `WRITE` (`1`), not `DELETE` (`2`)) **before** enabling strict `DELETE` inheritance.

### Required Audit Scope

Before shipping the opt-in flag, audit the platform and main plugins for:
- Calls to `/canAccessMap`, `/canAccess`, `/pathsAccessList`, and `IUnifiedRepository.hasAccess(...)` that request `DELETE` (`2`) when the operation is an edit, save, rename, or move rather than a delete.
- Primary repositories to inspect: `pentaho-platform` (`user-console`, `extensions`, `repository`), `pentaho-platform-plugin-interactive-reporting`, `pentaho-analyzer`, `pentaho-platform-plugin-dashboards`, `pentaho-scheduler-plugin`, PDI repository integration, and the **CTools family** (`CDF`, `CDE`, `CDA`, `CGG`, `CPF`, and `Sparkl`/`AppBuilder`).
- Existing automated test suites that assert folder `WRITE` permits deleting inheriting children created by another user.

---

## 6. Runtime State, Migration Modes, and Import/Restore

### 6.1 Persisted Repository Metadata as Runtime Source of Truth

Rather than reading a configuration flag at runtime in `PentahoEntryCollector`, the **repository itself** records which ACL model it uses via a persisted metadata property on the repository root (`/pentaho/pho:metadata/pho:strictDeleteInheritance`):

- **Brand-new repositories:** `DefaultBackingRepositoryLifecycleManager.startup()` creates the system tenant only on initial boot (`systemTenant != null`), immediately stamping `strictDeleteInheritance = true`. Fresh installations start directly on strict JCR inheritance with no conversion pass required.
- **Upgraded repositories:** Existing repositories lack the property and stay in legacy mode until an administrator runs the one-time migration or adoption step.
- **Why repository metadata rather than a runtime config flag:** It is cluster-safe (all nodes sharing a JCR database automatically enforce the same model), upgrade-safe (a future upgrade or config reset cannot accidentally flip a converted repository back to legacy mode), and genuinely one-way.
- **No chicken-and-egg problem:** `PentahoEntryCollector` reads `/pentaho` metadata lazily through Jackrabbit's `systemSession` (which bypasses ACL evaluation, just as `PentahoEntryCollector` already does for `rep:policy` and `AclMetadata`), caches the result in memory with epoch invalidation, and avoids caching while `/pentaho` does not yet exist during early bootstrap.
- **Why not `repository.xml`:** Jackrabbit copies `<WorkspaceSecurity>` from `repository.xml` into `workspaces/default/workspace.xml` on initial boot, so editing `repository.xml` has no effect on existing repositories.

### 6.2 One-Time, One-Way Migration Modes

Because some existing installations relied on legacy implicit `DELETE` while others never wanted it (and would find propagating explicit `DELETE` counterproductive), the startup `AclDeleteInheritanceMigrationLifecycleManager` (extending `AbstractBackingRepositoryLifecycleManager`) is controlled by a four-mode server setting (`strict-delete-inheritance-migration` in `pentaho.xml` or `-Dpentaho.repository.strictDeleteInheritanceMigration`):

| Mode              | Scans & writes report?                                            | Modifies ACLs? | Stamps `strictDeleteInheritance = true`? | Intended use case                                                                                |
| ----------------- | ----------------------------------------------------------------- | -------------- | ---------------------------------------- | ------------------------------------------------------------------------------------------------ |
| `off` (default)   | No                                                                | No             | No                                       | Stay on legacy behavior during upgrade.                                                          |
| `dry-run`         | Yes (writes full report of every `WOULD_ADD_DELETE` and conflict) | No             | No                                       | Preview exact repository impact before committing to `convert` or `adopt`.                       |
| `convert`         | Yes (writes conflict log when non-equivalent ACEs exist)          | Yes            | Yes                                      | Preserve legacy effective delete rights where possible, then lock repository into strict mode.   |
| `adopt`           | No                                                                | No             | Yes                                      | Switch directly to strict rules without propagating explicit `DELETE` onto existing folders.     |

Once `strictDeleteInheritance = true` is persisted on `/pentaho`, subsequent restarts ignore the migration setting.

### 6.3 Conversion Rules and Role Resolution (`convert` / `dry-run`)

The migration traverses all `pho:pentahoFolder` nodes under `/pentaho` (skipping `.trash` and inheriting folders). For each folder `F` with an explicit ACL (`isEntriesInheriting == false`) and an ACE granting `WRITE` without `DELETE` or `ALL` to a principal `P`, it inspects the effective ACL of `F`'s nearest non-inheriting ancestor:

| Condition on Folder `F`'s Effective Parent ACL for Principal `P`                 | Conversion Action                                                                                | Result                                                                                                          |
| -------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------- |
| `P` does **not** hold `WRITE`/`ALL` on `F`'s parent                              | Add `DELETE` to `P`'s ACE on `F`.                                                                | **Exact equivalent preserved:** `P` retains delete rights on inheriting children of `F` and still cannot delete `F` itself. |
| `P` **does** hold `WRITE`/`ALL` on `F`'s parent (directly, or via a role)        | **Do not silently escalate**; leave ACE unchanged and record a `CONFLICT_SKIPPED` entry in log.  | **No exact equivalent under Option A:** Adding `DELETE` to `F` would also allow `P` to delete `F` itself.       |
| `P` is a `USER`, parent grants `WRITE`/`ALL` to a `ROLE`, and role lookup fails  | **Conservative fallback:** leave ACE unchanged and record a `CONFLICT_SKIPPED` entry in log.     | Avoids silent privilege escalation when an external provider (e.g. LDAP/AD) is unavailable or user is stale.    |

To evaluate `USER` ACEs accurately against parent `ROLE` `WRITE`/`ALL` entries (for both local JCR and external security providers), `AclDeleteInheritanceMigrationLifecycleManager` resolves `IUserRoleListService` lazily via `PentahoSystem.get(IUserRoleListService.class)` during `startup()` — avoiding circular Spring dependencies in `repository.spring.xml` — and caches per-user role lookups for the duration of the scan.

### 6.4 Import and Restore Compatibility

Two distinct restore paths must be accounted for:

| Mechanism                                      | How Legacy vs. Strict Is Identified                                                                                  | Expected Behavior                                                                                              |
| ---------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| **Full JCR backup / database restore**         | `/pentaho/pho:metadata/pho:strictDeleteInheritance` is stored inside the JCR repository itself.                      | Restoring a legacy backup boots in legacy mode until migrated; restoring a strict backup boots in strict mode. |
| **Zip export / import (`exportManifest.xml`)** | Stamp `strictDeleteInheritance="true"` in `ExportManifestDto` on export from strict repos; legacy exports omit it.   | Compare the manifest marker against the target repository's persisted metadata (never the startup flag).       |

#### Zip Import Matrix (when `applyAclPermissions = true`)

| Source Zip (`exportManifest.xml`) | Target Repo Metadata | Behavior                                                                                                      |
| --------------------------------- | -------------------- | ------------------------------------------------------------------------------------------------------------- |
| Legacy (marker absent / `false`)  | Legacy (`false`)     | Import ACLs as-is.                                                                                            |
| Strict (`true`)                   | Strict (`true`)      | Import ACLs as-is.                                                                                            |
| Legacy (marker absent / `false`)  | Strict (`true`)      | **Mismatch:** apply `legacyAclImportMode` (`adopt` or `convert`) and record warnings/conflicts in import log. |
| Strict (`true`)                   | Legacy (`false`)     | Import ACLs as-is and log a warning that the legacy target repo still grants implicit `DELETE` on `WRITE`.    |

#### Controlling Legacy Zip Conversion on Import (`legacyAclImportMode`)

The startup migration setting (`strict-delete-inheritance-migration`) cannot govern imports because fresh installs never set it and migrated servers reset it to `off` after boot. Instead, introduce a dedicated import policy with two values:

- **`adopt` (recommended default):** Import folder ACLs as-is without propagating explicit `DELETE`, and write a clear warning to the import log noting that a legacy export was imported into a strict repository (pointing to `convert` if preserving legacy delete behavior is needed).
- **`convert`:** Apply the same conversion and parent-conflict checks as startup `convert` to imported explicit-ACL folders (adding `DELETE` where safe and logging non-equivalent conflicts).

**Why `adopt` should be the default:** It follows least privilege (never silently escalating imported ACLs with explicit `DELETE`), stays consistent with the opt-in startup default (`off`), and avoids polluting fresh strict repositories for customers who never wanted implicit `DELETE`. Operators performing a legacy-to-fresh zip upgrade who want identical legacy delete behavior can pass `legacyAclImportMode=convert` on the import request or set the server default during the migration window.

**Configuration precedence:**
1. Per-import request parameter `legacyAclImportMode` (REST `/api/repo/files/import` and `import-export.sh`, alongside `applyAclPermissions` and `overwriteAclPermissions`).
2. JVM system property `-Dpentaho.repository.legacyAclImportMode=adopt|convert`.
3. `pentaho.xml` setting `<legacy-acl-import-mode>adopt</legacy-acl-import-mode>`.
4. Built-in default: `adopt`.

---

## 7. Alternative Explored (Option B): Separate `DELETE_CHILDREN` Permission

### Concept

Add a new permission to `RepositoryFilePermission` — e.g., `DELETE_CHILDREN` — separating "delete items inside this folder" from "delete this folder itself" (matching Windows NTFS's `Delete` vs. `Delete subfolders and files`).

### Comparison: Option A vs. Option B

Note that **Option A and Option B are cumulative, not mutually exclusive**: Option A's fix in `PentahoEntryCollector` is a prerequisite for Option B, because as long as `WRITE` injects `jcr:removeNode` on inheriting children, a separate `DELETE_CHILDREN` permission would be bypassed by `WRITE`.

| Dimension                                     | Option A (Re-align with Standard JCR)                                  | Option B (Option A + Separate `DELETE_CHILDREN` Permission)             |
| --------------------------------------------- | ---------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| **Fixes `BISERVER-15497` and `PPUC-890`**     | Yes                                                                    | Yes                                                                     |
| **Eliminates inherited vs. explicit mismatch** | Yes                                                                   | Yes                                                                     |
| **Enables "Edit without Delete" & sticky bit** | Yes                                                                   | Yes                                                                     |
| **Container protected when parent is `READ`** | Yes                                                                    | Yes                                                                     |
| **Container protected when parent is `WRITE`** | No (cannot delete others' children in `F` without also allowing `F` deletion) | **Yes**                                                           |
| **100% lossless migration of existing repos** | Mostly; nested writable-parent cases logged as exceptions              | **Yes**                                                                 |
| **Standards alignment**                       | Standard JCR                                                           | Windows NTFS (requires custom JCR privilege + collector translation)    |
| **Implementation & UX cost / risk**           | **Low–Medium** (collector flag, audit, conversion listener)            | **High** (new enum, JCR privilege, REST API, Share UI redesign, docs)   |

**Shared constraints (both options):**
- Both require fixing `PPUC-891` and auditing platform/plugin `WRITE`/`DELETE` checks.
- Both require a migration strategy for existing installations that relied on `WRITE` granting child deletion.

### Why Option B Is Not Recommended Now

Protecting a container folder while allowing deletion inside it is a legitimate pattern, which is why NTFS supports it. However, in Pentaho repositories, the most common folder hierarchy (such as `/public` or `/public/Test` set to `READ`, with writable project folders beneath) already preserves container protection under Option A. Paying the full enum, JCR, REST API, and UI cost of Option B solely for the nested writable-parent case is disproportionate right now — especially because Option A can be delivered first and extended to Option B later if real customer demand justifies it.

---

## 8. Recommended Next Steps

1. **Fix `PPUC-891`** in `pentaho-platform-plugin-interactive-reporting` (`controller.js` should check `WRITE` only, not `WRITE && DELETE`).
2. **Audit platform and core plugins** for any other `canAccess` / `canAccessMap` / `hasAccess` checks that require `DELETE` for non-delete operations.
3. **Implement Option A behind an opt-in flag** in `PentahoEntryCollector.getEntries()` (switching to `!firstAccessControlledNode.isSame(node)` and removing the `break;` bug), with unit and integration tests covering `.ktr` updates (`PDI-10281`), inherited vs. explicit files (`PPUC-890`), and inherited subfolders (`BISERVER-15497`).
4. **Implement the one-time, one-way conversion** via `IBackingRepositoryLifecycleManager` with exception logging for nested writable-parent folders.
5. **Decide on rollout defaults** (opt-in OFF for 10.2 / 11.x maintenance releases; evaluate ON by default for fresh installs in the next major release).
