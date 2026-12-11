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

import org.pentaho.platform.api.engine.IPentahoSession;

/**
 * Detects whether the HTTP session backing a long-running import/export request has already been invalidated by the
 * servlet container.
 * <p>
 * Long-running operations such as a full system restore are executed synchronously on the request thread. The servlet
 * container only refreshes the session access time when a request starts, so a restore that runs for longer than the
 * configured {@code <session-timeout>} has its session expired while it is still in progress. Every subsequent
 * repository, security or scheduler call then fails with an unrelated looking error, which makes the resulting restore
 * log very hard to interpret.
 * <p>
 * This detector gives callers a cheap way to find out whether the session became invalid during such an operation, so
 * that an actionable message can be reported to the user. It relies only on the Servlet API contract that reading
 * from an invalidated session throws {@link IllegalStateException}, not on the exception text, which Tomcat localizes.
 * Probing the session once the operation has finished also catches failures that were swallowed during it, such as the
 * per-item failures {@code SolutionImportHandler} continues past.
 * <p>
 * <b>Detection is deliberately one-sided.</b> A {@code true} result is reliable: the session really was invalidated.
 * A {@code false} result must never be read as proof that the session is alive, because the probe depends on being
 * handed the container-backed session for the request thread: a detached implementation such as
 * {@code StandaloneSession} answers attribute reads normally and therefore always reports {@code false}.
 */
public class SessionExpirationDetector {

  /**
   * Attribute used only to probe the underlying {@code HttpSession}. Reading an attribute of an invalidated session
   * throws {@link IllegalStateException}; the attribute does not need to exist.
   */
  private static final String SESSION_LIVENESS_PROBE_ATTRIBUTE =
    "org.pentaho.platform.importexport.sessionLivenessProbe";

  /**
   * Checks whether the given session has already been invalidated by the servlet container. Any
   * {@link IllegalStateException} from this private attribute read is treated as expiration because a valid
   * {@link IPentahoSession} permits attribute reads regardless of whether the attribute exists.
   * <p>
   * <b>Contract:</b> the caller must pass the session actually bound to the request thread, normally
   * {@code PentahoSessionHolder.getSession()}. A detached session implementation such as
   * {@code StandaloneSession} never throws on attribute reads, so it always reports {@code false} and the caller
   * cannot rely on this probe alone.
   *
   * @param session the session to probe, may be {@code null}
   * @return {@code true} when the session is known to have been invalidated, {@code false} otherwise
   */
  public boolean isSessionExpired( IPentahoSession session ) {
    if ( session == null ) {
      return false;
    }

    try {
      session.getAttribute( SESSION_LIVENESS_PROBE_ATTRIBUTE );
      return false;
    } catch ( IllegalStateException e ) {
      return true;
    }
  }
}
