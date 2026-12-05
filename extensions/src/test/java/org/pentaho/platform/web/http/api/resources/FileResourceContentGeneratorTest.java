/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2002 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.mockito.MockedConstruction;
import org.pentaho.commons.util.repository.exception.PermissionDeniedException;
import org.pentaho.platform.api.engine.IParameterProvider;
import org.pentaho.platform.web.http.api.resources.services.FileService;

import java.io.OutputStream;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class FileResourceContentGeneratorTest {

  private static class TestContentGenerator extends FileResourceContentGenerator {
    @Override
    public void execute() {
    }

    @Override
    public void setOutputStream( OutputStream out ) {
    }

    @Override
    public void setRepositoryFile( org.pentaho.platform.api.repository2.unified.RepositoryFile file ) {
    }

    @Override
    public String getMimeType( String streamPropertyName ) {
      return "text/html";
    }
  }

  private TestContentGenerator createGenerator( Object httpResponse ) {
    IParameterProvider pathParams = mock( IParameterProvider.class );
    when( pathParams.getParameter( "httpresponse" ) ).thenReturn( httpResponse );

    TestContentGenerator generator = new TestContentGenerator();
    generator.setParameterProviders( Map.of( "path", pathParams ) );
    return generator;
  }

  private MockedConstruction<FileService> mockCanEdit( boolean canEdit ) {
    return mockConstruction( FileService.class,
      ( service, context ) -> when( service.doGetCanEdit() ).thenReturn( String.valueOf( canEdit ) ) );
  }

  @Test
  public void testCanEditReflectsTheConfiguredPermission() {
    try ( MockedConstruction<FileService> ignored = mockCanEdit( true ) ) {
      assertTrue( createGenerator( null ).canEdit() );
    }
    try ( MockedConstruction<FileService> ignored = mockCanEdit( false ) ) {
      assertFalse( createGenerator( null ).canEdit() );
    }
  }

  @Test
  public void testEnsureCanEditAllowsUsersThatCanEdit() throws Exception {
    HttpServletResponse response = mock( HttpServletResponse.class );

    try ( MockedConstruction<FileService> ignored = mockCanEdit( true ) ) {
      assertTrue( createGenerator( response ).ensureCanEdit() );
    }

    verify( response, never() ).sendError( HttpServletResponse.SC_FORBIDDEN );
  }

  @Test
  public void testEnsureCanEditRespondsForbiddenWhenUserCannotEdit() throws Exception {
    HttpServletResponse response = mock( HttpServletResponse.class );

    try ( MockedConstruction<FileService> ignored = mockCanEdit( false ) ) {
      assertFalse( createGenerator( response ).ensureCanEdit() );
    }

    verify( response ).sendError( HttpServletResponse.SC_FORBIDDEN );
  }

  @Test( expected = PermissionDeniedException.class )
  public void testEnsureCanEditThrowsWhenUserCannotEditAndThereIsNoResponse() throws Exception {
    try ( MockedConstruction<FileService> ignored = mockCanEdit( false ) ) {
      createGenerator( null ).ensureCanEdit();
    }
  }
}
