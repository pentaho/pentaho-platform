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

import net.sf.saxon.om.NodeInfo;
import net.sf.saxon.tree.iter.AxisIterator;
import net.sf.saxon.om.AxisInfo;
import net.sf.saxon.type.Type;
import org.pentaho.commons.connection.AbstractPentahoMetaData;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * @author wseyler
 * 
 *         TODO To change the template for this generated type comment go to Window - Preferences - Java - Code Style -
 *         Code Templates
 */
public class XQMetaData extends AbstractPentahoMetaData {
  public static final String DEFAULT_COLUMN_NAME = "Default Column"; //$NON-NLS-1$

  private Object[][] columnHeaders;

  private Object[][] rowHeaders;

  private XQConnection connection;

  int rowCount = 0;

  public XQMetaData( final XQConnection xqConnection, final Iterator iter ) {
    this.connection = xqConnection;
    List<Object> headers = new ArrayList<>();
    boolean hasDefaultColumn = false;
    while ( iter.hasNext() ) {
      rowCount++;
      Object obj = iter.next();
      if ( obj instanceof NodeInfo ) {
        collectNodeHeaders( (NodeInfo) obj, headers );
      } else {
        hasDefaultColumn = true;
      }
    }
    columnHeaders = buildColumnHeaders( headers, hasDefaultColumn );
  }

  private static void collectNodeHeaders( final NodeInfo node, final List<Object> headers ) {
    boolean processedChildren = false;
    AxisIterator aIter = node.iterateAxis( AxisInfo.DESCENDANT );
    Object descendent = aIter.next();
    while ( descendent != null ) {
      if ( ( descendent instanceof NodeInfo ) && ( ( (NodeInfo) descendent ).getNodeKind() == Type.ELEMENT ) ) {
        processedChildren = true;
        addUniqueHeader( headers, ( (NodeInfo) descendent ).getDisplayName() );
      }
      descendent = aIter.next();
    }
    if ( !processedChildren ) {
      addUniqueHeader( headers, node.getDisplayName() );
    }
  }

  private static void addUniqueHeader( final List<Object> headers, final Object header ) {
    if ( !headers.contains( header ) ) {
      headers.add( header );
    }
  }

  private static Object[][] buildColumnHeaders( final List<Object> headers, final boolean hasDefaultColumn ) {
    if ( headers.isEmpty() ) {
      return new Object[][] { { XQMetaData.DEFAULT_COLUMN_NAME } };
    }
    if ( hasDefaultColumn ) {
      addUniqueHeader( headers, DEFAULT_COLUMN_NAME );
    }
    return new Object[][] { headers.toArray() };
  }

  public int getRowCount() {
    return rowCount;
  }

  /*
   * (non-Javadoc)
   * 
   * @see org.pentaho.connection.IPentahoMetaData#getColumnHeaders()
   */
  @Override
  public Object[][] getColumnHeaders() {
    return columnHeaders;
  }

  /*
   * (non-Javadoc)
   * 
   * @see org.pentaho.connection.IPentahoMetaData#getRowHeaders()
   */
  @Override
  public Object[][] getRowHeaders() {
    return rowHeaders;
  }
}
