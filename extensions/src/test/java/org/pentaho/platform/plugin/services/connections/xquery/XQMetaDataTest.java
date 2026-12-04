/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.connections.xquery;

import net.sf.saxon.om.AxisInfo;
import net.sf.saxon.om.NodeInfo;
import net.sf.saxon.tree.iter.AxisIterator;
import net.sf.saxon.type.Type;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class XQMetaDataTest {

  @Test
  public void mixedResultsAddDefaultColumnAfterNodeColumns() {
    NodeInfo node = nodeWithElementColumn( "title" );
    XQMetaData metadata = new XQMetaData( null, Arrays.asList( node, Boolean.TRUE ).iterator() );

    assertEquals( 2, metadata.getRowCount() );
    assertEquals( 2, metadata.getColumnCount() );
    assertEquals( "title", metadata.getColumnHeaders()[0][0] );
    assertEquals( XQMetaData.DEFAULT_COLUMN_NAME, metadata.getColumnHeaders()[0][1] );
  }

  @Test
  public void scalarBeforeNodeStillAddsDefaultColumnAfterNodeColumns() {
    NodeInfo node = nodeWithElementColumn( "title" );
    XQMetaData metadata = new XQMetaData( null, Arrays.asList( Boolean.TRUE, node ).iterator() );

    assertEquals( "title", metadata.getColumnHeaders()[0][0] );
    assertEquals( XQMetaData.DEFAULT_COLUMN_NAME, metadata.getColumnHeaders()[0][1] );
  }

  @Test
  public void scalarOnlyResultsKeepDefaultColumn() {
    XQMetaData metadata = new XQMetaData( null, Collections.singletonList( Boolean.TRUE ).iterator() );

    assertEquals( 1, metadata.getColumnCount() );
    assertEquals( XQMetaData.DEFAULT_COLUMN_NAME, metadata.getColumnHeaders()[0][0] );
  }

  @Test
  public void nodeOnlyResultsDoNotAddDefaultColumn() {
    XQMetaData metadata = new XQMetaData( null, Collections.singletonList( nodeWithElementColumn( "title" ) ).iterator() );

    assertEquals( 1, metadata.getColumnCount() );
    assertEquals( "title", metadata.getColumnHeaders()[0][0] );
  }

  @Test
  public void mixedResultsDoNotDuplicateAnExistingDefaultColumn() {
    NodeInfo node = nodeWithElementColumn( XQMetaData.DEFAULT_COLUMN_NAME );
    XQMetaData metadata = new XQMetaData( null, Arrays.asList( node, Boolean.TRUE ).iterator() );

    assertEquals( 1, metadata.getColumnCount() );
    assertEquals( XQMetaData.DEFAULT_COLUMN_NAME, metadata.getColumnHeaders()[0][0] );
  }

  private NodeInfo nodeWithElementColumn( String name ) {
    NodeInfo node = mock( NodeInfo.class );
    NodeInfo child = mock( NodeInfo.class );
    AxisIterator axis = mock( AxisIterator.class );
    when( node.iterateAxis( AxisInfo.DESCENDANT ) ).thenReturn( axis );
    when( axis.next() ).thenReturn( child ).thenReturn( null );
    when( child.getNodeKind() ).thenReturn( (int) Type.ELEMENT );
    when( child.getDisplayName() ).thenReturn( name );
    return node;
  }
}
