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


package org.pentaho.platform.plugin.services.importexport;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SessionExpirationDetectorTest {

  private SessionExpirationDetector detector;

  @Before
  public void setUp() {
    detector = new SessionExpirationDetector();
  }

  //region isSessionExpired
  @Test
  public void shouldReturnFalseWhenSessionIsNull() {
    assertFalse( detector.isSessionExpired( null ) );
  }

  @Test
  public void shouldReturnFalseWhenSessionIsStillValid() {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getAttribute( anyString() ) ).thenReturn( null );

    assertFalse( detector.isSessionExpired( session ) );
  }

  @Test
  public void shouldReturnTrueWhenSessionThrowsIllegalStateException() {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getAttribute( anyString() ) ).thenThrow( new IllegalStateException( "localized container message" ) );

    assertTrue( detector.isSessionExpired( session ) );
  }
  //endregion
}
