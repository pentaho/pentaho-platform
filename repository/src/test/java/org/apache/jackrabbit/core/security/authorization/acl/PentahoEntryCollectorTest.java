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

package org.apache.jackrabbit.core.security.authorization.acl;

import org.apache.jackrabbit.api.JackrabbitWorkspace;
import org.apache.jackrabbit.api.security.JackrabbitAccessControlEntry;
import org.apache.jackrabbit.core.NodeImpl;
import org.apache.jackrabbit.core.SessionImpl;
import org.apache.jackrabbit.core.id.NodeId;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants;

import javax.jcr.Node;
import javax.jcr.Property;
import javax.jcr.observation.ObservationManager;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;
import java.security.Principal;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PentahoEntryCollectorTest {

  private SessionImpl systemSession;
  private Privilege removeNodePrivilege;
  private Privilege removeChildNodesPrivilege;
  private Privilege readPrivilege;
  private Principal roleA;
  private Principal roleB;
  private PentahoEntryCollector collector;

  @Before
  public void setUp() throws Exception {
    systemSession = mock( SessionImpl.class );
    JackrabbitWorkspace workspace = mock( JackrabbitWorkspace.class );
    ObservationManager obsMgr = mock( ObservationManager.class );
    AccessControlManager acMgr = mock( AccessControlManager.class );

    removeNodePrivilege = mockPrivilege( Privilege.JCR_REMOVE_NODE );
    removeChildNodesPrivilege = mockPrivilege( Privilege.JCR_REMOVE_CHILD_NODES );
    readPrivilege = mockPrivilege( Privilege.JCR_READ );

    NodeImpl rootNode = mock( NodeImpl.class );
    when( rootNode.getPath() ).thenReturn( "/" );
    when( systemSession.getRootNode() ).thenReturn( rootNode );
    when( systemSession.getNamespacePrefix( PentahoJcrConstants.PHO_NS ) ).thenReturn( "pho" );
    when( systemSession.getWorkspace() ).thenReturn( workspace );
    when( workspace.getObservationManager() ).thenReturn( obsMgr );
    when( systemSession.getAccessControlManager() ).thenReturn( acMgr );
    when( acMgr.privilegeFromName( Privilege.JCR_REMOVE_NODE ) ).thenReturn( removeNodePrivilege );
    when( acMgr.privilegeFromName( Privilege.JCR_REMOVE_CHILD_NODES ) ).thenReturn( removeChildNodesPrivilege );
    when( acMgr.privilegeFromName( any() ) ).thenAnswer( inv -> {
      String name = inv.getArgument( 0 );
      if ( Privilege.JCR_REMOVE_NODE.equals( name ) ) {
        return removeNodePrivilege;
      }
      if ( Privilege.JCR_REMOVE_CHILD_NODES.equals( name ) ) {
        return removeChildNodesPrivilege;
      }
      return mockPrivilege( name );
    } );

    roleA = () -> "RoleA";
    roleB = () -> "RoleB";

    collector = new PentahoEntryCollector( systemSession, mock( NodeId.class ), Collections.emptyMap() );
  }

  @After
  public void tearDown() {
    PentahoEntryCollector.invalidateStrictDeleteInheritanceCache();
  }

  private Privilege mockPrivilege( final String name ) {
    Privilege p = mock( Privilege.class );
    when( p.getName() ).thenReturn( name );
    when( p.isAggregate() ).thenReturn( false );
    when( p.getAggregatePrivileges() ).thenReturn( new Privilege[ 0 ] );
    return p;
  }

  private ACLTemplate mockAclWithEntries( final AccessControlEntry... entries ) throws Exception {
    ACLTemplate acl = mock( ACLTemplate.class );
    when( acl.getEntries() ).thenReturn( Arrays.asList( entries ) );
    when( acl.addAccessControlEntry( any( Principal.class ), any( Privilege[].class ) ) ).thenReturn( true );
    return acl;
  }

  private AccessControlEntry mockAce( final Principal principal, final Privilege... privileges ) {
    JackrabbitAccessControlEntry ace = mock( JackrabbitAccessControlEntry.class );
    when( ace.getPrincipal() ).thenReturn( principal );
    when( ace.getPrivileges() ).thenReturn( privileges );
    return ace;
  }

  private void mockRepositoryStrictMetadata( final boolean enabled ) throws Exception {
    Node pentahoRoot = mock( Node.class );
    Node metadataNode = mock( Node.class );
    Property prop = mock( Property.class );

    when( systemSession.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( systemSession.getNode( "/pentaho" ) ).thenReturn( pentahoRoot );
    when( pentahoRoot.hasNode( "pho:metadata" ) ).thenReturn( true );
    when( pentahoRoot.getNode( "pho:metadata" ) ).thenReturn( metadataNode );
    when( metadataNode.hasProperty( "pho:" + PentahoEntryCollector.STRICT_DELETE_INHERITANCE_METADATA ) )
        .thenReturn( true );
    when( metadataNode.getProperty( "pho:" + PentahoEntryCollector.STRICT_DELETE_INHERITANCE_METADATA ) )
        .thenReturn( prop );
    when( prop.getBoolean() ).thenReturn( enabled );
    PentahoEntryCollector.invalidateStrictDeleteInheritanceCache();
  }

  @Test
  public void testRuntimeUsesRepoMetadataAndDoesNotCacheBeforePentahoRootExists() throws Exception {
    // Before /pentaho exists, returns false and does not permanently cache
    when( systemSession.nodeExists( "/pentaho" ) ).thenReturn( false );
    assertFalse( collector.useStrictDeleteInheritance() );

    // Once /pentaho exists with strictDeleteInheritance=true, picks it up without needing cache invalidation
    Node pentahoRoot = mock( Node.class );
    Node metadataNode = mock( Node.class );
    Property prop = mock( Property.class );
    when( systemSession.nodeExists( "/pentaho" ) ).thenReturn( true );
    when( systemSession.getNode( "/pentaho" ) ).thenReturn( pentahoRoot );
    when( pentahoRoot.hasNode( "pho:metadata" ) ).thenReturn( true );
    when( pentahoRoot.getNode( "pho:metadata" ) ).thenReturn( metadataNode );
    when( metadataNode.hasProperty( "pho:" + PentahoEntryCollector.STRICT_DELETE_INHERITANCE_METADATA ) )
        .thenReturn( true );
    when( metadataNode.getProperty( "pho:" + PentahoEntryCollector.STRICT_DELETE_INHERITANCE_METADATA ) )
        .thenReturn( prop );
    when( prop.getBoolean() ).thenReturn( true );

    assertTrue( collector.useStrictDeleteInheritance() );
  }

  @Test
  public void testLegacyModeInjectsRemoveNodeOnInheritingFileForFirstAceOnly() throws Exception {
    mockRepositoryStrictMetadata( false );

    // Inheriting file: firstAccessControlledNode == node, nonInheritingNode == parent folder
    NodeImpl fileNode = mock( NodeImpl.class );
    NodeImpl parentFolder = mock( NodeImpl.class );
    when( fileNode.isSame( fileNode ) ).thenReturn( true );
    when( parentFolder.isSame( fileNode ) ).thenReturn( false );

    ACLTemplate acl = mockAclWithEntries(
        mockAce( roleA, readPrivilege, removeChildNodesPrivilege ),
        mockAce( roleB, readPrivilege, removeChildNodesPrivilege ) );

    collector.maybeInjectRemoveNodePrivilege( fileNode, fileNode, parentFolder, acl );

    verify( acl ).addAccessControlEntry( eq( roleA ), eq( new Privilege[] { removeNodePrivilege } ) );
    verify( acl, never() ).addAccessControlEntry( eq( roleB ), any( Privilege[].class ) );
  }

  @Test
  public void testStrictModeDoesNotInjectRemoveNodeOnInheritingFile() throws Exception {
    mockRepositoryStrictMetadata( true );

    // Inheriting file: firstAccessControlledNode == node, nonInheritingNode == parent folder
    NodeImpl fileNode = mock( NodeImpl.class );
    NodeImpl parentFolder = mock( NodeImpl.class );
    when( fileNode.isSame( fileNode ) ).thenReturn( true );
    when( parentFolder.isSame( fileNode ) ).thenReturn( false );

    ACLTemplate acl = mockAclWithEntries(
        mockAce( roleA, readPrivilege, removeChildNodesPrivilege ) );

    collector.maybeInjectRemoveNodePrivilege( fileNode, fileNode, parentFolder, acl );

    verify( acl, never() ).addAccessControlEntry( any( Principal.class ), any( Privilege[].class ) );
  }

  @Test
  public void testStrictModeInjectsRemoveNodeOnInternalSubnodeForAllMatchingAces() throws Exception {
    mockRepositoryStrictMetadata( true );

    // Internal .ktr subnode (e.g. jcr:content/pho:transformation/...):
    // firstAccessControlledNode == .ktr file node (!= subnode), nonInheritingNode == parent folder
    NodeImpl internalSubnode = mock( NodeImpl.class );
    NodeImpl ktrFileNode = mock( NodeImpl.class );
    NodeImpl parentFolder = mock( NodeImpl.class );
    when( ktrFileNode.isSame( internalSubnode ) ).thenReturn( false );
    when( parentFolder.isSame( internalSubnode ) ).thenReturn( false );

    ACLTemplate acl = mockAclWithEntries(
        mockAce( roleA, readPrivilege, removeChildNodesPrivilege ),
        mockAce( roleB, readPrivilege, removeChildNodesPrivilege ) );

    collector.maybeInjectRemoveNodePrivilege( internalSubnode, ktrFileNode, parentFolder, acl );

    // Both ACEs receive jcr:removeNode (premature break bug fixed in strict mode)
    verify( acl ).addAccessControlEntry( eq( roleA ), eq( new Privilege[] { removeNodePrivilege } ) );
    verify( acl ).addAccessControlEntry( eq( roleB ), eq( new Privilege[] { removeNodePrivilege } ) );
  }

  @Test
  public void testStrictModeSkipsAceThatAlreadyHasRemoveNode() throws Exception {
    mockRepositoryStrictMetadata( true );

    NodeImpl internalSubnode = mock( NodeImpl.class );
    NodeImpl ktrFileNode = mock( NodeImpl.class );
    when( ktrFileNode.isSame( internalSubnode ) ).thenReturn( false );

    ACLTemplate acl = mockAclWithEntries(
        mockAce( roleA, readPrivilege, removeChildNodesPrivilege, removeNodePrivilege ) );

    collector.maybeInjectRemoveNodePrivilege( internalSubnode, ktrFileNode, ktrFileNode, acl );

    verify( acl, never() ).addAccessControlEntry( any( Principal.class ), any( Privilege[].class ) );
  }
}
