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



package org.pentaho.platform.web.http.api.resources;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import jakarta.servlet.http.HttpServletResponse;
import org.pentaho.commons.util.repository.exception.PermissionDeniedException;
import org.pentaho.platform.api.engine.IParameterProvider;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.services.solution.SimpleContentGenerator;
import org.pentaho.platform.util.beans.ActionHarness;
import org.pentaho.platform.web.http.api.resources.services.FileService;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Iterator;

/**
 * Abstract class that enables a content generator to act like a Java Bean through the {@link IFileResourceRenderer} api
 * 
 * @author aaron
 */
public abstract class FileResourceContentGenerator extends SimpleContentGenerator implements IFileResourceRenderer {

  private static final long serialVersionUID = -2788935372334892908L;
  private static final Log logger = LogFactory.getLog( FileResourceContentGenerator.class );

  @Override
  public void createContent( OutputStream out ) throws Exception {
    IParameterProvider pathParams = parameterProviders.get( "path" ); //$NON-NLS-1$
    IParameterProvider requestParams = parameterProviders.get( IParameterProvider.SCOPE_REQUEST );

    RepositoryFile file = (RepositoryFile) pathParams.getParameter( "file" ); //$NON-NLS-1$

    ActionHarness harness = new ActionHarness( this );

    Iterator<?> iter = requestParams.getParameterNames();

    while ( iter.hasNext() ) {
      String paramName = (String) iter.next();
      harness.setValue( paramName, requestParams.getParameter( paramName ) );
    }

    this.setOutputStream( out );
    this.setRepositoryFile( file );
    this.execute();
  }

  /**
   * Whether the current user holds the edit permission configured in pentaho.xml (<code>edit-permission</code>).
   */
  protected boolean canEdit() {
    return Boolean.parseBoolean( new FileService().doGetCanEdit() );
  }

  /**
   * Checks the edit permission. When the user cannot edit, the request is answered with 403 and the caller must stop
   * processing.
   *
   * @return true if the user can edit and processing may continue
   * @throws PermissionDeniedException if the user cannot edit and there is no HTTP response to answer on
   */
  protected boolean ensureCanEdit() throws IOException, PermissionDeniedException {
    if ( canEdit() ) {
      return true;
    }

    IParameterProvider pathParams = parameterProviders.get( "path" );
    Object response = pathParams == null ? null : pathParams.getParameter( "httpresponse" );
    if ( response instanceof HttpServletResponse ) {
      ( (HttpServletResponse) response ).sendError( HttpServletResponse.SC_FORBIDDEN );
      return false;
    }

    throw new PermissionDeniedException();
  }

  @Override
  public String getMimeType() {
    return getMimeType( null );
  }

  @Override
  public Log getLogger() {
    return logger;
  }
}
