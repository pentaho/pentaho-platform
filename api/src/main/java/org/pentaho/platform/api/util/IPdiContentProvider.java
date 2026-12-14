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



package org.pentaho.platform.api.util;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public interface IPdiContentProvider {

  /**
   * When a user creates a input parameter but does not want it to be written by others, it uses the syntax of an "_"
   * (underscore) as prefix; so, if a user creates input parameter "_name", then the other users looking at it will know
   * that they should not change it.
   */
  public static final String PROTECTED_PARAMETER_PREFIX = "_";

  /**
   * given a ktr/kjb filePath, looks in its metadata for the existence of user input parameters, required to properly
   * execute
   * 
   * @param kettleFilePath
   *          ktr/kjb filePath
   * @return true if ktr/kjb required some user-input parameters to execute, false otherwise
   */
  boolean hasUserParameters( String kettleFilePath );

  /**
   * lists user input parameters for a given a ktr/kjb filePath
   * 
   * @param kettleFilePath
   *          ktr/kjb filePath
   * @return list of user input parameters' name
   */
  Map<String, String> getUserParameters( String kettleFilePath );

  /**
   * lists variables for a given a ktr/kjb filePath, without user-set variables
   *
   * @param kettleFilePath
   *          ktr/kjb filePath
   * @return list of variables' name
   * @deprecated Use {@link #getVariables(String, Map)}. This method stays for backward compatibility.
   */
  @Deprecated
  default Map<String, String> getVariables( String kettleFilePath ) {
    return getVariables( kettleFilePath, Collections.emptyMap() );
  }

  /**
   * lists variables for a given ktr/kjb filePath. The provider sets the user-set variables in the variable space
   * before it loads the file, and again after it loads the file, because loading can override them. The caller
   * does not apply them again.
   * <p>
   * The result maps each variable the file uses to its value. A user-set value replaces the value in the file.
   * The provider ignores user-set variables with a blank name or value. The provider never applies
   * {@code Internal.*} user-set variables, because Kettle sets them itself. The result can hold the current
   * {@code Internal.*} values, unless the Kettle setting that hides Internal variables is on.
   *
   * @param kettleFilePath ktr/kjb filePath
   * @param userSetVariables variables that the user set, or an empty map when the user set none
   * @return map of variable names to values
   */
  Map<String, String> getVariables( String kettleFilePath, Map<String, String> userSetVariables );

  /**
   * lists user input parameters for a given FileObject
   * 
   * @param fileObject
   *                   ktr/kjb FileObject
   * @return list of user input parameters' name
   */
  default Map<String, String> getUserParameters( Object fileObject ) {
    return new HashMap<>();
  }

  /**
   * lists variables for a given ktr/kjb FileObject, without user-set variables
   *
   * @param fileObject
   *                   ktr/kjb FileObject
   * @return list of variables' name
   * @deprecated Use {@link #getVariables(Object, Map)}. This method stays for backward compatibility.
   */
  @Deprecated
  default Map<String, String> getVariables( Object fileObject ) {
    return getVariables( fileObject, Collections.emptyMap() );
  }

  /**
   * lists variables for a given ktr/kjb FileObject. The provider sets the user-set variables in the variable space
   * before it loads the file, and again after it loads the file, because loading can override them. The caller
   * does not apply them again. The result has the same content rules as {@link #getVariables(String, Map)}.
   * <p>
   * The default implementation returns an empty map. An empty map means that the provider does not support
   * FileObject. It does not mean that the file has no variables.
   *
   * @param fileObject ktr/kjb FileObject
   * @param userSetVariables variables that the user set, or an empty map when the user set none
   * @return map of variable names to values; empty unless the provider supports FileObject
   */
  default Map<String, String> getVariables( Object fileObject, Map<String, String> userSetVariables ) {
    return new HashMap<>();
  }
}
