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
   * lists variables for a given a ktr/kjb filePath
   *
   * @param kettleFilePath
   *          ktr/kjb filePath
   * @return list of variables' name
   */
  Map<String, String> getVariables( String kettleFilePath );

  /**
   * lists variables for a ktr/kjb file in a Project context
   *
   * @param kettleFilePath ktr/kjb filePath
   * @param projectDir canonical Project directory
   * @return list of variables' name
   */
  default Map<String, String> getVariables( String kettleFilePath, String projectDir ) {
    return getVariables( kettleFilePath );
  }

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
   * lists variables for a given ktr/kjb FileObject
   *
   * @param fileObject
   *                   ktr/kjb FileObject
   * @return list of variables' name
   */
  default Map<String, String> getVariables( Object fileObject ) {
    return new HashMap<>();
  }

  /**
   * lists variables for a ktr/kjb FileObject in a Project context
   *
   * @param fileObject ktr/kjb FileObject
   * @param projectDir canonical Project directory
   * @return list of variables' name
   */
  default Map<String, String> getVariables( Object fileObject, String projectDir ) {
    return getVariables( fileObject );
  }
}
