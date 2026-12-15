/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-12-14
 ******************************************************************************/

package org.pentaho.mantle.client.dialogs;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression coverage for the empty upload-log popup in BISERVER-15814.
 */
public class ImportLogTest {

  private static final String HEADER = "<html><body>Log session start time example<br><table><tr>"
    + "<th>Import File</th><th>Level</th><th>Message</th></tr>";
  private static final String FOOTER = "</table><br></body></html>";

  @Test
  public void shouldSuppressEmptyRepositoryLog() {
    assertFalse( new ImportLog( HEADER + FOOTER ).hasMessages() );
  }

  @Test
  public void shouldSuppressEmptyVerboseRepositoryLog() {
    String verboseHeader = HEADER.replace( "<th>Import File</th>", "<th>Time</th><th>Import File</th>" )
      .replace( "<th>Message</th>", "<th>File:Line</th><th>Message</th>" );

    assertFalse( new ImportLog( verboseHeader + FOOTER ).hasMessages() );
  }

  @Test
  public void shouldShowActualErrorsWithDefaultLogging() {
    String entry = "<tr><td title=\"importFile\">report.prpt</td>"
      + "<td title=\"Level\">ERROR</td><td title=\"Message\">Import failed</td></tr>";

    assertTrue( new ImportLog( HEADER + entry + FOOTER ).hasMessages() );
  }

  @Test
  public void shouldShowShortAndVerboseLogEntries() {
    assertTrue( new ImportLog( HEADER + "<tr><td>Warning</td></tr>" + FOOTER ).hasMessages() );
    assertTrue( new ImportLog( HEADER + "<tr><td>Debug details</td></tr>" + FOOTER ).hasMessages() );
  }

  @Test
  public void shouldPreserveUnexpectedErrorResponses() {
    assertTrue( new ImportLog( "java.lang.IllegalStateException: Import failed" ).hasMessages() );
    assertTrue( new ImportLog( "<html><body>Import failed</body></html>" ).hasMessages() );
  }

  @Test
  public void shouldHandleBodyOnlyLogReturnedByUploadForm() {
    assertFalse( new ImportLog( HEADER.replace( "<html><body>", "" ) + "</table><br>" ).hasMessages() );
  }

  @Test
  public void shouldSuppressMissingOrEmptyResponses() {
    assertFalse( new ImportLog( null ).hasMessages() );
    assertFalse( new ImportLog( "" ).hasMessages() );
    assertFalse( new ImportLog( "<br>\n" ).hasMessages() );
  }
}
