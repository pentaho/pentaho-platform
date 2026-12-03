package org.pentaho.platform.api.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

public class IPdiContentProviderProjectTest {

  @Test
  public void getVariablesHasProjectContextOverload() throws Exception {
    assertNotNull( IPdiContentProvider.class.getMethod( "getVariables", String.class, String.class ) );
  }
}
