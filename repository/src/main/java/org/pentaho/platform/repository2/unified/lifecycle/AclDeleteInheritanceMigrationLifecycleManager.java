/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.lifecycle;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.jackrabbit.core.security.authorization.acl.PentahoEntryCollector;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.ServerRepositoryPaths;
import org.pentaho.platform.repository2.unified.jcr.IPathConversionHelper;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileAclUtils;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.pentaho.platform.repository2.unified.jcr.JcrTenantUtils;
import org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants;
import org.springframework.extensions.jcr.JcrCallback;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallbackWithoutResult;
import org.springframework.transaction.support.TransactionTemplate;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One-time, one-way repository ACL migration lifecycle manager for strict {@code DELETE} inheritance.
 * <p>
 * Runtime enforcement in {@link PentahoEntryCollector} is governed by the persisted repository metadata property
 * {@link #STRICT_DELETE_INHERITANCE_METADATA}. This lifecycle manager handles existing repositories on startup
 * according to the configured {@link MigrationMode}:
 * <ul>
 *   <li>{@link MigrationMode#OFF} (default): no action; repository remains on legacy rules.</li>
 *   <li>{@link MigrationMode#DRY_RUN}: scans folders, reports every ACE that would be converted and every
 *       non-equivalent conflict to the report file, without modifying ACLs or stamping the repository marker.</li>
 *   <li>{@link MigrationMode#CONVERT}: adds {@code DELETE} to explicit folder {@code WRITE} ACEs where the principal
 *       does not hold {@code WRITE}/{@code ALL} on the effective parent ACL, logs non-equivalent conflicts, and stamps
 *       {@link #STRICT_DELETE_INHERITANCE_METADATA}.</li>
 *   <li>{@link MigrationMode#ADOPT}: stamps {@link #STRICT_DELETE_INHERITANCE_METADATA} immediately without modifying
 *       any existing folder ACLs (for installations that prefer strict inheritance without propagating explicit
 *       {@code DELETE}).</li>
 * </ul>
 */
public class AclDeleteInheritanceMigrationLifecycleManager extends AbstractBackingRepositoryLifecycleManager {

  private static final Log logger = LogFactory.getLog( AclDeleteInheritanceMigrationLifecycleManager.class );

  public static final String STRICT_DELETE_INHERITANCE_METADATA =
      PentahoEntryCollector.STRICT_DELETE_INHERITANCE_METADATA;
  public static final String MIGRATION_MODE_SETTING = "strict-delete-inheritance-migration"; //$NON-NLS-1$
  public static final String MIGRATION_MODE_SYS_PROP =
      "pentaho.repository.strictDeleteInheritanceMigration"; //$NON-NLS-1$
  public static final String REPORT_LOG_PATH_SYS_PROP =
      "pentaho.repository.aclDeleteMigrationReportLog"; //$NON-NLS-1$
  private static final String DEFAULT_REPORT_FILENAME =
      "acl-delete-inheritance-migration-report.log"; //$NON-NLS-1$
  private static final String TRASH_FOLDER_NAME = ".trash"; //$NON-NLS-1$

  public enum MigrationMode {
    OFF,
    DRY_RUN,
    CONVERT,
    ADOPT;

    public static MigrationMode parse( final String raw ) {
      if ( raw == null || raw.trim().isEmpty() ) {
        return OFF;
      }
      String normalized = raw.trim().toLowerCase( Locale.ROOT ).replace( '-', '_' );
      switch ( normalized ) {
        case "dry_run":
        case "dryrun":
          return DRY_RUN;
        case "convert":
          return CONVERT;
        case "adopt":
          return ADOPT;
        case "off":
        case "false":
          return OFF;
        default:
          logger.warn( "Unrecognized " + MIGRATION_MODE_SETTING + " value '" + raw + "'; defaulting to OFF." );
          return OFF;
      }
    }
  }

  private String reportLogPath;
  private IUserRoleListService userRoleListService;

  public AclDeleteInheritanceMigrationLifecycleManager( final TransactionTemplate txnTemplate,
      final JcrTemplate adminJcrTemplate, final IPathConversionHelper pathConversionHelper ) {
    super( txnTemplate, adminJcrTemplate, pathConversionHelper );
  }

  public void setReportLogPath( final String reportLogPath ) {
    this.reportLogPath = reportLogPath;
  }

  public String getReportLogPath() {
    return reportLogPath;
  }

  public void setUserRoleListService( final IUserRoleListService userRoleListService ) {
    this.userRoleListService = userRoleListService;
  }

  protected IUserRoleListService resolveUserRoleListService() {
    if ( this.userRoleListService != null ) {
      return this.userRoleListService;
    }
    try {
      return PentahoSystem.get( IUserRoleListService.class );
    } catch ( Throwable t ) {
      logger.debug( "IUserRoleListService not available during lifecycle startup; using conservative role check.", t );
      return null;
    }
  }

  protected MigrationMode resolveMigrationMode() {
    String sysProp = System.getProperty( MIGRATION_MODE_SYS_PROP );
    if ( sysProp != null ) {
      return MigrationMode.parse( sysProp );
    }
    return MigrationMode.parse( PentahoSystem.getSystemSetting( MIGRATION_MODE_SETTING, "off" ) ); //$NON-NLS-1$
  }

  @Override
  public void startup() {
    if ( Boolean.TRUE.equals( doesMetadataExists( STRICT_DELETE_INHERITANCE_METADATA ) ) ) {
      return;
    }

    MigrationMode mode = resolveMigrationMode();
    if ( mode == MigrationMode.OFF ) {
      return;
    }

    if ( mode == MigrationMode.ADOPT ) {
      logger.info( "Adopting strict DELETE inheritance without modifying existing folder ACLs." );
      addMetadataToRepository( STRICT_DELETE_INHERITANCE_METADATA );
      PentahoEntryCollector.invalidateStrictDeleteInheritanceCache();
      return;
    }

    boolean dryRun = ( mode == MigrationMode.DRY_RUN );
    logger.info( dryRun
        ? "Starting dry-run scan for ACL strict DELETE inheritance migration (no changes will be persisted)."
        : "Starting one-time ACL strict DELETE inheritance migration." );

    MigrationReport report = runMigration( dryRun );

    if ( dryRun ) {
      Path writtenPath = writeReportLog( report, true );
      logger.info( "ACL strict DELETE inheritance dry-run complete. Folders scanned: " + report.getFoldersScanned()
          + ", folders that would be updated: " + report.getFoldersUpdated()
          + ", ACEs that would be converted: " + report.getConvertedEntries().size()
          + ", conflicts: " + report.getExceptions().size()
          + ". Report written to: " + writtenPath );
      return;
    }

    if ( !report.getExceptions().isEmpty() ) {
      Path writtenPath = writeReportLog( report, false );
      logger.warn( "ACL strict DELETE inheritance migration completed with " + report.getExceptions().size()
          + " non-equivalent ACE(s) left unchanged. Review details in: " + writtenPath );
    }
    logger.info( "ACL strict DELETE inheritance migration complete. Folders scanned: " + report.getFoldersScanned()
        + ", folders updated: " + report.getFoldersUpdated()
        + ", ACEs converted: " + report.getConvertedEntries().size()
        + ", exceptions logged: " + report.getExceptions().size() + "." );

    addMetadataToRepository( STRICT_DELETE_INHERITANCE_METADATA );
    PentahoEntryCollector.invalidateStrictDeleteInheritanceCache();
  }

  MigrationReport runMigration( final boolean dryRun ) {
    final MigrationReport report = new MigrationReport();
    final IUserRoleListService roleListService = resolveUserRoleListService();
    final Map<String, Set<String>> userRolesCache = new HashMap<String, Set<String>>();

    txnTemplate.execute( new TransactionCallbackWithoutResult() {
      @Override
      protected void doInTransactionWithoutResult( final TransactionStatus status ) {
        adminJcrTemplate.execute( new JcrCallback() {
          @Override
          public Object doInJcr( final Session session ) throws IOException, RepositoryException {
            PentahoJcrConstants pentahoJcrConstants = new PentahoJcrConstants( session );
            String rootPath = ServerRepositoryPaths.getPentahoRootFolderPath();
            if ( !session.nodeExists( rootPath ) ) {
              throw new IllegalStateException( "Repository root folder does not exist: " + rootPath );
            }
            Node rootNode = session.getNode( rootPath );
            NodeIterator children = rootNode.getNodes();
            while ( children.hasNext() ) {
              Node child = children.nextNode();
              traverseFolder( session, pentahoJcrConstants, child, rootPath, dryRun, roleListService, userRolesCache,
                  report );
            }
            if ( !dryRun ) {
              session.save();
            }
            return null;
          }
        } );
      }
    } );
    return report;
  }

  void traverseFolder( final Session session, final PentahoJcrConstants pentahoJcrConstants, final Node node,
      final String rootPath, final boolean dryRun, final IUserRoleListService roleListService,
      final Map<String, Set<String>> userRolesCache, final MigrationReport report ) throws RepositoryException {
    if ( !isPentahoFolder( pentahoJcrConstants, node ) || TRASH_FOLDER_NAME.equals( node.getName() ) ) {
      return;
    }

    report.incrementFoldersScanned();
    processFolder( session, pentahoJcrConstants, node, rootPath, dryRun, roleListService, userRolesCache, report );

    NodeIterator children = node.getNodes();
    while ( children.hasNext() ) {
      Node child = children.nextNode();
      traverseFolder( session, pentahoJcrConstants, child, rootPath, dryRun, roleListService, userRolesCache, report );
    }
  }

  void processFolder( final Session session, final PentahoJcrConstants pentahoJcrConstants, final Node folderNode,
      final String rootPath, final boolean dryRun, final IUserRoleListService roleListService,
      final Map<String, Set<String>> userRolesCache, final MigrationReport report ) throws RepositoryException {
    RepositoryFileAcl acl = getAcl( session, pentahoJcrConstants, folderNode.getIdentifier() );
    if ( acl == null || acl.isEntriesInheriting() ) {
      return;
    }

    List<RepositoryFileAce> aces = acl.getAces();
    if ( aces == null || aces.isEmpty() ) {
      return;
    }

    EffectiveParentAcl parentAcl = null;
    boolean folderModified = false;
    List<RepositoryFileAce> updatedAces = new ArrayList<RepositoryFileAce>( aces.size() );
    String folderPath = folderNode.getPath();

    for ( RepositoryFileAce ace : aces ) {
      EnumSet<RepositoryFilePermission> perms = ace.getPermissions();
      if ( needsEvaluation( perms ) ) {
        if ( parentAcl == null ) {
          parentAcl = findEffectiveParentAcl( session, pentahoJcrConstants, folderNode, rootPath );
        }
        String conflictReason =
            checkParentWriteConflict( parentAcl, ace.getSid(), folderPath, roleListService, userRolesCache );
        if ( conflictReason != null ) {
          report.addException( new MigrationExceptionEntry(
              folderPath,
              ace.getSid().getName(),
              ace.getSid().getType().name(),
              parentAcl.getSourcePath(),
              conflictReason ) );
          updatedAces.add( ace );
        } else {
          EnumSet<RepositoryFilePermission> newPerms = EnumSet.copyOf( perms );
          newPerms.add( RepositoryFilePermission.DELETE );
          updatedAces.add( new RepositoryFileAce( ace.getSid(), newPerms ) );
          folderModified = true;
          report.addConvertedEntry( new ConvertedAceEntry(
              folderPath,
              ace.getSid().getName(),
              ace.getSid().getType().name(),
              parentAcl.getSourcePath() ) );
        }
      } else {
        updatedAces.add( ace );
      }
    }

    if ( folderModified ) {
      if ( !dryRun ) {
        RepositoryFileAcl updatedAcl = new RepositoryFileAcl.Builder( acl )
            .clearAces()
            .aces( updatedAces )
            .build();
        updateAcl( session, updatedAcl );
      }
      report.incrementFoldersUpdated();
    }
  }

  static boolean needsEvaluation( final EnumSet<RepositoryFilePermission> perms ) {
    return perms != null
        && perms.contains( RepositoryFilePermission.WRITE )
        && !perms.contains( RepositoryFilePermission.DELETE )
        && !perms.contains( RepositoryFilePermission.ALL );
  }

  EffectiveParentAcl findEffectiveParentAcl( final Session session, final PentahoJcrConstants pentahoJcrConstants,
      final Node folderNode, final String rootPath ) throws RepositoryException {
    Node current = folderNode.getParent();
    while ( current != null && current.getDepth() > 0 ) {
      String path = current.getPath();
      if ( isPentahoFolder( pentahoJcrConstants, current ) ) {
        RepositoryFileAcl currentAcl = getAcl( session, pentahoJcrConstants, current.getIdentifier() );
        if ( currentAcl != null && !currentAcl.isEntriesInheriting() ) {
          return new EffectiveParentAcl( path, currentAcl.getAces() );
        }
      }
      if ( rootPath.equals( path ) ) {
        break;
      }
      current = current.getParent();
    }
    return new EffectiveParentAcl( rootPath, new ArrayList<RepositoryFileAce>() );
  }

  String checkParentWriteConflict( final EffectiveParentAcl parentAcl, final RepositoryFileSid sid,
      final String folderPath, final IUserRoleListService roleListService,
      final Map<String, Set<String>> userRolesCache ) {
    if ( parentAcl == null || parentAcl.getAces() == null ) {
      return null;
    }

    List<String> parentWriteRoles = new ArrayList<String>();
    for ( RepositoryFileAce parentAce : parentAcl.getAces() ) {
      EnumSet<RepositoryFilePermission> parentPerms = parentAce.getPermissions();
      if ( parentPerms == null
          || ( !parentPerms.contains( RepositoryFilePermission.WRITE )
              && !parentPerms.contains( RepositoryFilePermission.ALL ) ) ) {
        continue;
      }
      if ( sid.equals( parentAce.getSid() ) ) {
        return "Principal has WRITE/ALL on effective parent ACL (" + parentAcl.getSourcePath()
            + "); adding DELETE here would allow deleting this folder itself.";
      }
      if ( sid.getType() == RepositoryFileSid.Type.USER
          && parentAce.getSid().getType() == RepositoryFileSid.Type.ROLE ) {
        parentWriteRoles.add( parentAce.getSid().getName() );
      }
    }

    if ( !parentWriteRoles.isEmpty() ) {
      Set<String> userRoles = lookupUserRoles( folderPath, sid.getName(), roleListService, userRolesCache );
      if ( userRoles == null ) {
        return "Role(s) " + parentWriteRoles + " have WRITE/ALL on effective parent ACL ("
            + parentAcl.getSourcePath() + ") and user '" + sid.getName()
            + "' role membership could not be resolved; skipping to avoid allowing deletion of this folder.";
      }
      for ( String parentRole : parentWriteRoles ) {
        if ( userRoles.contains( parentRole ) ) {
          return "User '" + sid.getName() + "' belongs to role '" + parentRole
              + "' which has WRITE/ALL on effective parent ACL (" + parentAcl.getSourcePath()
              + "); adding DELETE here would allow deleting this folder itself.";
        }
      }
    }
    return null;
  }

  protected Set<String> lookupUserRoles( final String folderPath, final String username,
      final IUserRoleListService roleListService, final Map<String, Set<String>> userRolesCache ) {
    if ( roleListService == null ) {
      return null;
    }
    ITenant tenant = resolveTenant( folderPath );
    String cacheKey = ( tenant != null ? tenant.getId() : "" ) + "|" + username; //$NON-NLS-1$ //$NON-NLS-2$
    if ( userRolesCache.containsKey( cacheKey ) ) {
      return userRolesCache.get( cacheKey );
    }
    try {
      List<String> roles = roleListService.getRolesForUser( tenant, username );
      Set<String> roleSet = roles != null ? new HashSet<String>( roles ) : new HashSet<String>();
      userRolesCache.put( cacheKey, roleSet );
      return roleSet;
    } catch ( Throwable t ) {
      logger.warn( "Unable to resolve roles for user '" + username + "' via IUserRoleListService.", t );
      userRolesCache.put( cacheKey, null );
      return null;
    }
  }

  protected ITenant resolveTenant( final String folderPath ) {
    try {
      return JcrTenantUtils.getTenant( folderPath, true );
    } catch ( Throwable t ) {
      return null;
    }
  }

  protected boolean isPentahoFolder( final PentahoJcrConstants pentahoJcrConstants, final Node node )
      throws RepositoryException {
    return JcrRepositoryFileUtils.isPentahoFolder( pentahoJcrConstants, node );
  }

  protected RepositoryFileAcl getAcl( final Session session, final PentahoJcrConstants pentahoJcrConstants,
      final String nodeId ) throws RepositoryException {
    return JcrRepositoryFileAclUtils.getAcl( session, pentahoJcrConstants, nodeId );
  }

  protected void updateAcl( final Session session, final RepositoryFileAcl acl ) throws RepositoryException {
    JcrRepositoryFileAclUtils.updateAcl( session, acl );
  }

  Path resolveReportLogPath() {
    String configured = System.getProperty( REPORT_LOG_PATH_SYS_PROP );
    if ( configured == null || configured.trim().isEmpty() ) {
      configured = this.reportLogPath;
    }
    if ( configured != null && !configured.trim().isEmpty() ) {
      return Paths.get( configured.trim() );
    }
    if ( PentahoSystem.getApplicationContext() != null ) {
      String solutionRoot = PentahoSystem.getApplicationContext().getSolutionRootPath();
      if ( solutionRoot != null && !solutionRoot.trim().isEmpty() ) {
        Path parent = Paths.get( solutionRoot ).toAbsolutePath().normalize().getParent();
        if ( parent != null ) {
          return parent.resolve( "logs" ).resolve( DEFAULT_REPORT_FILENAME );
        }
      }
    }
    return Paths.get( System.getProperty( "java.io.tmpdir" ), DEFAULT_REPORT_FILENAME );
  }

  Path writeReportLog( final MigrationReport report, final boolean dryRun ) {
    Path target = resolveReportLogPath();
    try {
      Path parent = target.getParent();
      if ( parent != null ) {
        Files.createDirectories( parent );
      }
      try ( BufferedWriter writer = Files.newBufferedWriter( target, StandardCharsets.UTF_8,
          StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE ) ) {
        writer.write( dryRun
            ? "# Pentaho ACL Strict DELETE Inheritance Migration - DRY-RUN REPORT (no changes persisted)"
            : "# Pentaho ACL Strict DELETE Inheritance Migration - Non-Equivalent ACE Exceptions" );
        writer.newLine();
        writer.write( "# Generated: " + Instant.now() );
        writer.newLine();
        writer.write( "# Folders scanned: " + report.getFoldersScanned()
            + " | Folders " + ( dryRun ? "that would be updated: " : "updated: " ) + report.getFoldersUpdated()
            + " | ACEs " + ( dryRun ? "that would be converted: " : "converted: " ) + report.getConvertedEntries().size()
            + " | Conflicts: " + report.getExceptions().size() );
        writer.newLine();
        if ( dryRun && !report.getConvertedEntries().isEmpty() ) {
          writer.write( "# ACTION | FOLDER_PATH | PRINCIPAL_TYPE | PRINCIPAL_NAME | PARENT_ACL_SOURCE" );
          writer.newLine();
          for ( ConvertedAceEntry entry : report.getConvertedEntries() ) {
            writer.write( "WOULD_ADD_DELETE | " + entry.getFolderPath() + " | " + entry.getPrincipalType() + " | "
                + entry.getPrincipalName() + " | " + entry.getParentAclSourcePath() );
            writer.newLine();
          }
        }
        if ( !report.getExceptions().isEmpty() ) {
          writer.write( "# ACTION | FOLDER_PATH | PRINCIPAL_TYPE | PRINCIPAL_NAME | PARENT_ACL_SOURCE | REASON" );
          writer.newLine();
          for ( MigrationExceptionEntry entry : report.getExceptions() ) {
            writer.write( "CONFLICT_SKIPPED | " + entry.getFolderPath() + " | " + entry.getPrincipalType() + " | "
                + entry.getPrincipalName() + " | " + entry.getParentAclSourcePath() + " | " + entry.getReason() );
            writer.newLine();
          }
        }
      }
    } catch ( IOException e ) {
      logger.error( "Failed to write ACL migration report log to " + target, e );
    }
    return target;
  }

  @Override
  public void newTenant() {
  }

  @Override
  public void newTenant( final ITenant tenant ) {
  }

  @Override
  public void newUser() {
  }

  @Override
  public void newUser( final ITenant tenant, final String username ) {
  }

  @Override
  public void shutdown() {
  }

  static final class EffectiveParentAcl {
    private final String sourcePath;
    private final List<RepositoryFileAce> aces;

    EffectiveParentAcl( final String sourcePath, final List<RepositoryFileAce> aces ) {
      this.sourcePath = sourcePath;
      this.aces = aces;
    }

    String getSourcePath() {
      return sourcePath;
    }

    List<RepositoryFileAce> getAces() {
      return aces;
    }
  }

  public static final class ConvertedAceEntry {
    private final String folderPath;
    private final String principalName;
    private final String principalType;
    private final String parentAclSourcePath;

    public ConvertedAceEntry( final String folderPath, final String principalName, final String principalType,
        final String parentAclSourcePath ) {
      this.folderPath = folderPath;
      this.principalName = principalName;
      this.principalType = principalType;
      this.parentAclSourcePath = parentAclSourcePath;
    }

    public String getFolderPath() {
      return folderPath;
    }

    public String getPrincipalName() {
      return principalName;
    }

    public String getPrincipalType() {
      return principalType;
    }

    public String getParentAclSourcePath() {
      return parentAclSourcePath;
    }
  }

  public static final class MigrationExceptionEntry {
    private final String folderPath;
    private final String principalName;
    private final String principalType;
    private final String parentAclSourcePath;
    private final String reason;

    public MigrationExceptionEntry( final String folderPath, final String principalName, final String principalType,
        final String parentAclSourcePath, final String reason ) {
      this.folderPath = folderPath;
      this.principalName = principalName;
      this.principalType = principalType;
      this.parentAclSourcePath = parentAclSourcePath;
      this.reason = reason;
    }

    public String getFolderPath() {
      return folderPath;
    }

    public String getPrincipalName() {
      return principalName;
    }

    public String getPrincipalType() {
      return principalType;
    }

    public String getParentAclSourcePath() {
      return parentAclSourcePath;
    }

    public String getReason() {
      return reason;
    }
  }

  public static final class MigrationReport {
    private int foldersScanned;
    private int foldersUpdated;
    private final List<ConvertedAceEntry> convertedEntries = new ArrayList<ConvertedAceEntry>();
    private final List<MigrationExceptionEntry> exceptions = new ArrayList<MigrationExceptionEntry>();

    void incrementFoldersScanned() {
      foldersScanned++;
    }

    void incrementFoldersUpdated() {
      foldersUpdated++;
    }

    void addConvertedEntry( final ConvertedAceEntry entry ) {
      convertedEntries.add( entry );
    }

    void addException( final MigrationExceptionEntry entry ) {
      exceptions.add( entry );
    }

    public int getFoldersScanned() {
      return foldersScanned;
    }

    public int getFoldersUpdated() {
      return foldersUpdated;
    }

    public List<ConvertedAceEntry> getConvertedEntries() {
      return convertedEntries;
    }

    public List<MigrationExceptionEntry> getExceptions() {
      return exceptions;
    }
  }
}
