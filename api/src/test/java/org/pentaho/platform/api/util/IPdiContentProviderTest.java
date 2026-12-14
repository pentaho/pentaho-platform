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
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings( "deprecation" )
class IPdiContentProviderTest {

  private static final Map<String, String> VARIABLES = Map.of( "VariableTest", "default" );

  private Object requestedFile;
  private Map<String, String> requestedUserSetVariables;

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
    public Map<String, String> getVariables( String kettleFilePath, Map<String, String> userSetVariables ) {
      requestedFile = kettleFilePath;
      requestedUserSetVariables = userSetVariables;
      return VARIABLES;
    }

    @Override
    public Map<String, String> getVariables( Object fileObject, Map<String, String> userSetVariables ) {
      requestedFile = fileObject;
      requestedUserSetVariables = userSetVariables;
      return VARIABLES;
    }
  };

  @Test
  void legacyPathLookupPassesNoUserSetVariables() {
    assertEquals( VARIABLES, provider.getVariables( "/home/admin/file.ktr" ) );

    assertEquals( "/home/admin/file.ktr", requestedFile );
    assertTrue( requestedUserSetVariables.isEmpty() );
  }

  @Test
  void legacyFileLookupPassesNoUserSetVariables() {
    Object file = new Object();

    assertEquals( VARIABLES, provider.getVariables( file ) );

    assertEquals( file, requestedFile );
    assertTrue( requestedUserSetVariables.isEmpty() );
  }

  @Test
  void fileLookupWithUserSetVariablesIsEmptyWhenNotSupported() {
    IPdiContentProvider pathOnlyProvider = new IPdiContentProvider() {
      @Override
      public boolean hasUserParameters( String kettleFilePath ) {
        return false;
      }

      @Override
      public Map<String, String> getUserParameters( String kettleFilePath ) {
        return Map.of();
      }

      @Override
      public Map<String, String> getVariables( String kettleFilePath, Map<String, String> userSetVariables ) {
        return VARIABLES;
      }
    };

    assertTrue( pathOnlyProvider.getVariables( new Object(), Map.of( "userVar", "value" ) ).isEmpty() );
    assertTrue( pathOnlyProvider.getVariables( new Object() ).isEmpty() );
  }
}
