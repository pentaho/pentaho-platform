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

package org.pentaho.platform.api.util;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@SuppressWarnings( "deprecation" )
class IPdiContentProviderProjectTest {

  private static final Map<String, String> VARIABLES = Map.of( "VariableTest", "default" );
  private static final Map<String, String> PATH_VARIABLES = Map.of( "PathVariable", "path" );
  private static final Map<String, String> FILE_VARIABLES = Map.of( "FileVariable", "file" );

  private Object requestedFile;
  private String requestedProjectDir = "not called";

  private final IPdiContentProvider provider = new IPdiContentProvider() {
    @Override
    public boolean hasUserParameters( String kettleFilePath ) {
      return false;
    }

    @Override
    public Map<String, String> getUserParameters( String kettleFilePath ) {
      return Map.of();
    }

    @Override
    public Map<String, String> getVariables( String kettleFilePath, String projectDir ) {
      requestedFile = kettleFilePath;
      requestedProjectDir = projectDir;
      return VARIABLES;
    }

    @Override
    public Map<String, String> getVariables( Object fileObject, String projectDir ) {
      requestedFile = fileObject;
      requestedProjectDir = projectDir;
      return VARIABLES;
    }
  };

  private final IPdiContentProvider legacyProvider = new IPdiContentProvider() {
    @Override
    public boolean hasUserParameters( String kettleFilePath ) {
      return false;
    }

    @Override
    public Map<String, String> getUserParameters( String kettleFilePath ) {
      return Map.of();
    }

    @Override
    public Map<String, String> getVariables( String kettleFilePath ) {
      return PATH_VARIABLES;
    }

    @Override
    public Map<String, String> getVariables( Object fileObject ) {
      return FILE_VARIABLES;
    }
  };

  @Test
  void legacyPathLookupUsesProjectLookupWithoutProject() {
    assertEquals( VARIABLES, provider.getVariables( "/home/admin/file.ktr" ) );

    assertEquals( "/home/admin/file.ktr", requestedFile );
    assertNull( requestedProjectDir );
  }

  @Test
  void legacyFileLookupUsesProjectLookupWithoutProject() {
    Object file = new Object();

    assertEquals( VARIABLES, provider.getVariables( file ) );

    assertEquals( file, requestedFile );
    assertNull( requestedProjectDir );
  }

  @Test
  void projectPathLookupUsesLegacyLookup() {
    assertEquals( PATH_VARIABLES, legacyProvider.getVariables( "/home/admin/file.ktr", "/projects/demo" ) );
  }

  @Test
  void projectFileLookupUsesLegacyLookup() {
    assertEquals( FILE_VARIABLES, legacyProvider.getVariables( new Object(), "/projects/demo" ) );
  }
}
