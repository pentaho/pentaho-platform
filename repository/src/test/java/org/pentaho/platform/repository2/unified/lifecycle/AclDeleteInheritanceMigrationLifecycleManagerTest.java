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

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.repository2.unified.jcr.IPathConversionHelper;
import org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants;
import org.pentaho.platform.repository2.unified.lifecycle.AclDeleteInheritanceMigrationLifecycleManager.MigrationMode;
import org.springframework.extensions.jcr.JcrCallback;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class AclDeleteInheritanceMigrationLifecycleManagerTest {

  @Rule
  public TemporaryFolder tempFolder = new TemporaryFolder();

  private TransactionTemplate txnTemplate;
  private JcrTemplate adminJcrTemplate;
  private IPathConversionHelper pathConversionHelper;
  private Session session;

  private Map<String, RepositoryFileAcl> aclStore;
  private Map<String, RepositoryFileAcl> updatedAcls;
  private Map<String, Boolean> folderNodes;
  private MigrationMode migrationMode;
  private boolean metadataExists;
  private boolean metadataAdded;
  private File reportLogFile;

  private TestableMigrationLifecycleManager manager;

  @Before
  public void setUp() throws Exception {
    txnTemplate = mock( TransactionTemplate.class );
    adminJcrTemplate = mock( JcrTemplate.class );
    pathConversionHelper = mock( IPathConversionHelper.class );
    session = mock( Session.class );

    when( session.getNamespacePrefix( any() ) ).thenReturn( "pho" );
    when( txnTemplate.execute( any( TransactionCallback.class ) ) ).thenAnswer( inv -> {
      TransactionCallback<?> cb = inv.getArgument( 0 );
      return cb.doInTransaction( mock( TransactionStatus.class ) );
    } );
    when( adminJcrTemplate.execute( any( JcrCallback.class ) ) ).thenAnswer( inv -> {
      JcrCallback cb = inv.getArgument( 0 );
      return cb.doInJcr( session );
    } );

    aclStore = new HashMap<>();
    updatedAcls = new HashMap<>();
    folderNodes = new HashMap<>();
    migrationMode = MigrationMode.CONVERT;
    metadataExists = false;
    metadataAdded = false;
    reportLogFile = new File( tempFolder.getRoot(), "acl-migration-report.log" );

    manager = new TestableMigrationLifecycleManager( txnTemplate, adminJcrTemplate, pathConversionHelper );
    manager.setReportLogPath( reportLogFile.getAbsolutePath() );
  }

  @Test
  public void testMigrationModeParsing() {
    assertEquals( MigrationMode.OFF, MigrationMode.parse( null ) );
    assertEquals( MigrationMode.OFF, MigrationMode.parse( "" ) );
    assertEquals( MigrationMode.OFF, MigrationMode.parse( "off" ) );
    assertEquals( MigrationMode.DRY_RUN, MigrationMode.parse( "dry-run" ) );
    assertEquals( MigrationMode.DRY_RUN, MigrationMode.parse( "DRY_RUN" ) );
    assertEquals( MigrationMode.CONVERT, MigrationMode.parse( "convert" ) );
    assertEquals( MigrationMode.ADOPT, MigrationMode.parse( "adopt" ) );
    assertEquals( MigrationMode.OFF, MigrationMode.parse( "unknown" ) );
  }

  @Test
  public void testStartupDoesNothingWhenModeOff() {
    migrationMode = MigrationMode.OFF;
    manager.startup();

    assertFalse( metadataAdded );
    assertTrue( updatedAcls.isEmpty() );
    assertFalse( reportLogFile.exists() );
  }

  @Test
  public void testStartupDoesNothingWhenAlreadyMigrated() {
    migrationMode = MigrationMode.CONVERT;
    metadataExists = true;
    manager.startup();

    assertFalse( metadataAdded );
    assertTrue( updatedAcls.isEmpty() );
  }

  @Test
  public void testAdoptModeStampsMetadataWithoutModifyingAcls() throws Exception {
    migrationMode = MigrationMode.ADOPT;
    manager.startup();

    assertTrue( metadataAdded );
    assertTrue( updatedAcls.isEmpty() );
    assertFalse( reportLogFile.exists() );
  }

  @Test
  public void testDryRunWritesReportWithoutModifyingAclsOrStampingMetadata() throws Exception {
    migrationMode = MigrationMode.DRY_RUN;
    RepositoryFileSid role = new RepositoryFileSid( "PowerUser", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    Node subFolder = mockFolder( "id-sub", "/pentaho/tenant0/public/Sub", "Sub", 4 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, subFolder );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( subFolder.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );
    aclStore.put( "id-sub", new RepositoryFileAcl.Builder( "id-sub", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertFalse( metadataAdded );
    assertTrue( updatedAcls.isEmpty() );
    assertTrue( reportLogFile.exists() );
    String logContent = new String( Files.readAllBytes( reportLogFile.toPath() ), StandardCharsets.UTF_8 );
    assertTrue( logContent.contains( "DRY-RUN REPORT" ) );
    assertTrue( logContent.contains( "WOULD_ADD_DELETE | /pentaho/tenant0/public | ROLE | PowerUser" ) );
    assertTrue( logContent.contains( "CONFLICT_SKIPPED | /pentaho/tenant0/public/Sub | ROLE | PowerUser" ) );
  }

  @Test
  public void testLosslessConversionAddsDeleteWhenParentHasNoWrite() throws Exception {
    RepositoryFileSid role = new RepositoryFileSid( "PowerUser", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    // /pentaho -> /pentaho/tenant0 -> /pentaho/tenant0/public (READ) -> /pentaho/tenant0/public/Write (READ+WRITE)
    Node writeFolder = mockFolder( "id-write", "/pentaho/tenant0/public/Write", "Write", 4 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, writeFolder );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( writeFolder.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ ) )
        .build() );
    aclStore.put( "id-write", new RepositoryFileAcl.Builder( "id-write", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertTrue( metadataAdded );
    assertFalse( reportLogFile.exists() );
    assertEquals( 1, updatedAcls.size() );
    RepositoryFileAcl converted = updatedAcls.get( "id-write" );
    assertNotNull( converted );
    assertFalse( converted.isEntriesInheriting() );
    assertEquals( 1, converted.getAces().size() );
    assertEquals(
        EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE ),
        converted.getAces().get( 0 ).getPermissions() );
  }

  @Test
  public void testConflictLoggedAndUnchangedWhenParentHasWrite() throws Exception {
    RepositoryFileSid role = new RepositoryFileSid( "PowerUser", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    // /pentaho/tenant0/public (READ+WRITE) -> /pentaho/tenant0/public/Sub (explicit READ+WRITE)
    Node subFolder = mockFolder( "id-sub", "/pentaho/tenant0/public/Sub", "Sub", 4 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, subFolder );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( subFolder.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );
    aclStore.put( "id-sub", new RepositoryFileAcl.Builder( "id-sub", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertTrue( metadataAdded );
    // publicFolder was converted (parent tenantFolder had no WRITE for role), subFolder was NOT converted
    assertTrue( updatedAcls.containsKey( "id-public" ) );
    assertFalse( updatedAcls.containsKey( "id-sub" ) );

    assertTrue( reportLogFile.exists() );
    String logContent = new String( Files.readAllBytes( reportLogFile.toPath() ), StandardCharsets.UTF_8 );
    assertTrue( logContent.contains( "/pentaho/tenant0/public/Sub" ) );
    assertTrue( logContent.contains( "PowerUser" ) );
    assertTrue( logContent.contains( "/pentaho/tenant0/public" ) );
  }

  @Test
  public void testUserAceWithRoleServiceResolvesMemberVsNonMember() throws Exception {
    RepositoryFileSid parentRole = new RepositoryFileSid( "Editors", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid alice = new RepositoryFileSid( "alice", RepositoryFileSid.Type.USER );
    RepositoryFileSid bob = new RepositoryFileSid( "bob", RepositoryFileSid.Type.USER );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    IUserRoleListService roleService = mock( IUserRoleListService.class );
    when( roleService.getRolesForUser( any(), eq( "alice" ) ) ).thenReturn( Arrays.asList( "Authenticated", "Editors" ) );
    when( roleService.getRolesForUser( any(), eq( "bob" ) ) ).thenReturn( Collections.singletonList( "Authenticated" ) );
    manager.setUserRoleListService( roleService );

    Node subFolder = mockFolder( "id-sub", "/pentaho/tenant0/public/Sub", "Sub", 4 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, subFolder );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( subFolder.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( parentRole, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE,
            RepositoryFilePermission.DELETE ) )
        .build() );
    aclStore.put( "id-sub", new RepositoryFileAcl.Builder( "id-sub", owner )
        .entriesInheriting( false )
        .ace( alice, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .ace( bob, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertTrue( metadataAdded );
    RepositoryFileAcl updatedSub = updatedAcls.get( "id-sub" );
    assertNotNull( updatedSub );
    // alice IS in Editors -> stays READ+WRITE and logged as conflict
    assertEquals( EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ),
        updatedSub.getAces().get( 0 ).getPermissions() );
    // bob is NOT in Editors -> safely converted to READ+WRITE+DELETE
    assertEquals(
        EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE ),
        updatedSub.getAces().get( 1 ).getPermissions() );

    assertTrue( reportLogFile.exists() );
    String logContent = new String( Files.readAllBytes( reportLogFile.toPath() ), StandardCharsets.UTF_8 );
    assertTrue( logContent.contains( "alice" ) );
    assertTrue( logContent.contains( "Editors" ) );
    assertFalse( logContent.contains( "bob" ) );
  }

  @Test
  public void testUserAceFallsBackToConservativeConflictWhenRoleServiceUnavailable() throws Exception {
    RepositoryFileSid parentRole = new RepositoryFileSid( "Authenticated", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid user = new RepositoryFileSid( "alice", RepositoryFileSid.Type.USER );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    // No IUserRoleListService configured -> conservative fallback
    Node subFolder = mockFolder( "id-sub", "/pentaho/tenant0/public/Sub", "Sub", 4 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, subFolder );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( subFolder.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( parentRole, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE,
            RepositoryFilePermission.DELETE ) )
        .build() );
    aclStore.put( "id-sub", new RepositoryFileAcl.Builder( "id-sub", owner )
        .entriesInheriting( false )
        .ace( user, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertTrue( metadataAdded );
    assertFalse( updatedAcls.containsKey( "id-sub" ) );
    assertTrue( reportLogFile.exists() );
    String logContent = new String( Files.readAllBytes( reportLogFile.toPath() ), StandardCharsets.UTF_8 );
    assertTrue( logContent.contains( "alice" ) );
    assertTrue( logContent.contains( "Authenticated" ) );
  }

  @Test
  public void testInheritingFoldersAndTrashAreSkipped() throws Exception {
    RepositoryFileSid role = new RepositoryFileSid( "PowerUser", RepositoryFileSid.Type.ROLE );
    RepositoryFileSid owner = new RepositoryFileSid( "admin", RepositoryFileSid.Type.USER );

    Node inheritingChild = mockFolder( "id-inh", "/pentaho/tenant0/public/Inh", "Inh", 4 );
    Node trashFolder = mockFolder( "id-trash", "/pentaho/tenant0/.trash", ".trash", 3 );
    Node publicFolder = mockFolder( "id-public", "/pentaho/tenant0/public", "public", 3, inheritingChild );
    Node tenantFolder = mockFolder( "id-tenant", "/pentaho/tenant0", "tenant0", 2, publicFolder, trashFolder );
    Node rootFolder = mockFolder( "id-root", "/pentaho", "pentaho", 1, tenantFolder );

    when( inheritingChild.getParent() ).thenReturn( publicFolder );
    when( publicFolder.getParent() ).thenReturn( tenantFolder );
    when( trashFolder.getParent() ).thenReturn( tenantFolder );
    when( tenantFolder.getParent() ).thenReturn( rootFolder );

    when( session.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( session.getNode( "/pentaho" ) ).thenReturn( rootFolder );

    aclStore.put( "id-tenant", new RepositoryFileAcl.Builder( "id-tenant", owner ).entriesInheriting( false ).build() );
    aclStore.put( "id-public", new RepositoryFileAcl.Builder( "id-public", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.ALL ) )
        .build() );
    aclStore.put( "id-inh", new RepositoryFileAcl.Builder( "id-inh", owner )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .entriesInheriting( true )
        .build() );
    aclStore.put( "id-trash", new RepositoryFileAcl.Builder( "id-trash", owner )
        .entriesInheriting( false )
        .ace( role, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
        .build() );

    manager.startup();

    assertTrue( metadataAdded );
    assertTrue( updatedAcls.isEmpty() );
    assertFalse( reportLogFile.exists() );
  }

  private Node mockFolder( final String id, final String path, final String name, final int depth,
      final Node... children ) throws RepositoryException {
    Node node = mock( Node.class );
    when( node.getIdentifier() ).thenReturn( id );
    when( node.getPath() ).thenReturn( path );
    when( node.getName() ).thenReturn( name );
    when( node.getDepth() ).thenReturn( depth );
    when( node.getNodes() ).thenAnswer( inv -> nodeIteratorOf( children ) );
    folderNodes.put( id, Boolean.TRUE );
    return node;
  }

  private NodeIterator nodeIteratorOf( final Node... nodes ) {
    final Iterator<Node> it = Arrays.asList( nodes ).iterator();
    NodeIterator ni = mock( NodeIterator.class );
    when( ni.hasNext() ).thenAnswer( inv -> it.hasNext() );
    when( ni.nextNode() ).thenAnswer( inv -> it.next() );
    return ni;
  }

  private class TestableMigrationLifecycleManager extends AclDeleteInheritanceMigrationLifecycleManager {

    TestableMigrationLifecycleManager( final TransactionTemplate txnTemplate, final JcrTemplate adminJcrTemplate,
        final IPathConversionHelper pathConversionHelper ) {
      super( txnTemplate, adminJcrTemplate, pathConversionHelper );
    }

    @Override
    protected MigrationMode resolveMigrationMode() {
      return migrationMode;
    }

    @Override
    protected ITenant resolveTenant( final String folderPath ) {
      return null;
    }

    @Override
    public Boolean doesMetadataExists( final String metadataProperty ) {
      return metadataExists;
    }

    @Override
    public void addMetadataToRepository( final String metadataProperty ) {
      metadataAdded = true;
    }

    @Override
    protected boolean isPentahoFolder( final PentahoJcrConstants pentahoJcrConstants, final Node node )
        throws RepositoryException {
      return Boolean.TRUE.equals( folderNodes.get( node.getIdentifier() ) );
    }

    @Override
    protected RepositoryFileAcl getAcl( final Session session, final PentahoJcrConstants pentahoJcrConstants,
        final String nodeId ) {
      return aclStore.get( nodeId );
    }

    @Override
    protected void updateAcl( final Session session, final RepositoryFileAcl acl ) {
      updatedAcls.put( acl.getId().toString(), acl );
      aclStore.put( acl.getId().toString(), acl );
    }
  }
}
