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

/**
 * Identifies empty repository import logs without suppressing other upload responses.
 */
final class ImportLog {

  private final String html;

  ImportLog( String html ) {
    this.html = html;
  }

  boolean hasMessages() {
    if ( html == null || html.trim().length() <= 5 ) {
      return false;
    }

    // RepositoryImportHTMLLayout always emits these headers, even when no events were logged.
    boolean repositoryLog = html.contains( "<th>Import File</th>" ) && html.contains( "<th>Message</th>" );
    return !repositoryLog || html.contains( "<td" );
  }
}
