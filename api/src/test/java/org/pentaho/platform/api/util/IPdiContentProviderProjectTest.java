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

class IPdiContentProviderProjectTest {

  private static final Map<String, String> PATH_VARIABLES = Map.of( "pathVariable", "pathDefault" );
  private static final Map<String, String> FILE_VARIABLES = Map.of( "fileVariable", "fileDefault" );

  private final IPdiContentProvider projectUnawareProvider = new IPdiContentProvider() {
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
  void projectPathLookupFallsBackToProjectUnawareLookup() {
    assertEquals( PATH_VARIABLES, projectUnawareProvider.getVariables( "/home/admin/file.ktr", "/projects/demo" ) );
  }

  @Test
  void projectFileLookupFallsBackToProjectUnawareLookup() {
    assertEquals( FILE_VARIABLES, projectUnawareProvider.getVariables( new Object(), "/projects/demo" ) );
  }
}
