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
import net.sf.saxon.om.Item;
import net.sf.saxon.om.NodeInfo;
import net.sf.saxon.om.SequenceIterator;
import net.sf.saxon.query.DynamicQueryContext;
import net.sf.saxon.query.XQueryExpression;
import net.sf.saxon.tree.iter.AxisIterator;
import net.sf.saxon.tree.wrapper.VirtualNode;
import net.sf.saxon.type.Type;
import net.sf.saxon.value.Base64BinaryValue;
import net.sf.saxon.value.BigDecimalValue;
import net.sf.saxon.value.BigIntegerValue;
import net.sf.saxon.value.BooleanValue;
import net.sf.saxon.value.DateTimeValue;
import net.sf.saxon.value.DateValue;
import net.sf.saxon.value.DoubleValue;
import net.sf.saxon.value.FloatValue;
import net.sf.saxon.value.HexBinaryValue;
import net.sf.saxon.value.Int64Value;
import net.sf.saxon.value.ObjectValue;
import net.sf.saxon.value.StringValue;
import org.junit.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Date;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class XQResultSetTest {

  @Test
  public void testConvertToJavaPreservesNodeInfo() throws Exception {
    NodeInfo node = mock( NodeInfo.class );

    assertSame( node, XQResultSet.convertToJava( node ) );
  }

  @Test
  public void testConvertToJavaUnwrapsVirtualNode() throws Exception {
    VirtualNode node = mock( VirtualNode.class );
    NodeInfo underlyingNode = mock( NodeInfo.class );
    when( node.getUnderlyingNode() ).thenReturn( underlyingNode );

    assertSame( underlyingNode, XQResultSet.convertToJava( node ) );
  }

  @Test
  public void testConvertToJavaUnwrapsNestedVirtualNode() throws Exception {
    VirtualNode outer = mock( VirtualNode.class );
    VirtualNode inner = mock( VirtualNode.class );
    NodeInfo underlyingNode = mock( NodeInfo.class );
    when( outer.getUnderlyingNode() ).thenReturn( inner );
    when( inner.getUnderlyingNode() ).thenReturn( underlyingNode );

    assertSame( underlyingNode, XQResultSet.convertToJava( outer ) );
  }

  @Test
  public void testConvertToJavaUnwrapsObjectValue() throws Exception {
    Object value = new Object();

    assertSame( value, XQResultSet.convertToJava( new ObjectValue<Object>( value ) ) );
  }

  @Test
  public void testConvertToJavaConvertsNumericValues() throws Exception {
    assertEquals( new BigDecimal( "12.34" ), XQResultSet.convertToJava( new BigDecimalValue( new BigDecimal( "12.34" ) ) ) );
    assertEquals( Long.valueOf( 42 ), XQResultSet.convertToJava( new Int64Value( 42 ) ) );
    assertEquals( Long.valueOf( Long.MIN_VALUE ), XQResultSet.convertToJava( new Int64Value( Long.MIN_VALUE ) ) );
    assertEquals( Long.valueOf( Long.MAX_VALUE ), XQResultSet.convertToJava( new Int64Value( Long.MAX_VALUE ) ) );
    BigInteger largePositive = BigInteger.valueOf( Long.MAX_VALUE ).add( BigInteger.ONE );
    assertEquals( largePositive, XQResultSet.convertToJava( new BigIntegerValue( largePositive ) ) );
    BigInteger largeNegative = BigInteger.valueOf( Long.MIN_VALUE ).subtract( BigInteger.ONE );
    assertEquals( largeNegative, XQResultSet.convertToJava( new BigIntegerValue( largeNegative ) ) );
    assertEquals( Double.valueOf( 1.5D ), XQResultSet.convertToJava( new DoubleValue( 1.5D ) ) );
    assertEquals( Float.valueOf( 1.5F ), XQResultSet.convertToJava( new FloatValue( 1.5F ) ) );
  }

  @Test
  public void testConvertToJavaConvertsBooleanValue() throws Exception {
    assertEquals( Boolean.TRUE, XQResultSet.convertToJava( BooleanValue.TRUE ) );
  }

  @Test
  public void testConvertToJavaConvertsOtherAtomicValuesToStrings() throws Exception {
    assertEquals( "value", XQResultSet.convertToJava( new StringValue( "value" ) ) );
  }

  @Test
  public void testConvertToJavaConvertsDates() {
    Date expectedDate = Date.from( Instant.parse( "2024-01-02T00:00:00Z" ) );
    assertEquals( expectedDate, XQResultSet.convertToJava( new DateValue( LocalDate.of( 2024, 1, 2 ) ) ) );
    assertEquals( expectedDate, XQResultSet.convertToJava(
        DateTimeValue.fromLocalDateTime( LocalDateTime.of( 2024, 1, 2, 0, 0 ) ) ) );
  }

  @Test
  public void testConvertToJavaConvertsBinaryValuesToLexicalStrings() {
    assertEquals( "AQID", XQResultSet.convertToJava( new Base64BinaryValue( new byte[] { 1, 2, 3 } ) ) );
    assertEquals( "0A0B", XQResultSet.convertToJava( new HexBinaryValue( new byte[] { 10, 11 } ) ) );
  }

  @Test
  public void testConvertToJavaPreservesOtherItems() {
    Item item = mock( Item.class );

    assertSame( item, XQResultSet.convertToJava( item ) );
  }

  @Test
  public void testEvaluatePreservesNodesAndDecodesMixedSequence() throws Exception {
    NodeInfo bookNode = nodeWithElement( "title", "Everyday Italian" );
    XQueryExpression exp = mock( XQueryExpression.class );
    DynamicQueryContext dynamicContext = mock( DynamicQueryContext.class );
    SequenceIterator iterator = mock( SequenceIterator.class );
    when( exp.iterator( dynamicContext ) ).thenReturn( iterator );
    when( iterator.next() ).thenReturn( bookNode, BooleanValue.TRUE, null );

    XQResultSet resultSet = new XQResultSet( null, exp, dynamicContext, null );

    assertEquals( 2, resultSet.getRowCount() );
    assertEquals( 2, resultSet.getColumnCount() );
    assertArrayEquals( new Object[] { "title", XQMetaData.DEFAULT_COLUMN_NAME },
        resultSet.getMetaData().getColumnHeaders()[0] );
    assertArrayEquals( new Object[] { "Everyday Italian", "" }, resultSet.next() );
    assertArrayEquals( new Object[] { "", "true" }, resultSet.next() );
    assertNull( resultSet.next() );
  }

  @Test
  public void testEvaluateRespectsMaxRows() throws Exception {
    XQConnection connection = mock( XQConnection.class );
    when( connection.getMaxRows() ).thenReturn( 1 );
    XQueryExpression exp = mock( XQueryExpression.class );
    DynamicQueryContext dynamicContext = mock( DynamicQueryContext.class );
    SequenceIterator iterator = mock( SequenceIterator.class );
    when( exp.iterator( dynamicContext ) ).thenReturn( iterator );
    when( iterator.next() ).thenReturn( new Int64Value( 1 ), new Int64Value( 2 ), null );

    XQResultSet resultSet = new XQResultSet( connection, exp, dynamicContext, null );

    assertEquals( 1, resultSet.getRowCount() );
    assertArrayEquals( new Object[] { "1" }, resultSet.next() );
    assertNull( resultSet.next() );
  }

  private NodeInfo nodeWithElement( String name, String value ) {
    NodeInfo node = mock( NodeInfo.class );
    NodeInfo child = mock( NodeInfo.class );
    when( child.getNodeKind() ).thenReturn( (int) Type.ELEMENT );
    when( child.getDisplayName() ).thenReturn( name );
    when( child.getStringValue() ).thenReturn( value );
    when( node.iterateAxis( AxisInfo.DESCENDANT ) ).thenAnswer( invocation -> {
      AxisIterator axis = mock( AxisIterator.class );
      when( axis.next() ).thenReturn( child, (NodeInfo) null );
      return axis;
    } );
    return node;
  }
}
