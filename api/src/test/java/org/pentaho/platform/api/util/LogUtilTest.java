/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.api.util;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogUtilTest {

  @Test
  void addAppenderWithLevelCapturesInfoAndRestoresThePreviousConfiguration() {
    String loggerName = "org.pentaho.test.dynamic." + UUID.randomUUID();
    Logger logger = LogManager.getLogger( loggerName );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    StringWriter output = new StringWriter();
    Appender appender = LogUtil.makeAppender( loggerName + ".appender", output, "%m" );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( appender, logger, Level.INFO, null ) ) {
      logger.info( "application_123456789_0001" );

      assertEquals( "application_123456789_0001", output.toString() );
      assertEquals( Level.INFO, configuration.getLoggers().get( loggerName ).getLevel() );
    }

    assertFalse( configuration.getLoggers().containsKey( loggerName ) );
  }

  @Test
  void addAppenderWithLevelRestoresAnExistingLoggerLevel() {
    String loggerName = "org.pentaho.test.existing." + UUID.randomUUID();
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig loggerConfig = new LoggerConfig( loggerName, Level.ERROR, true );
    configuration.addLogger( loggerName, loggerConfig );
    context.updateLoggers();

    Appender appender = LogUtil.makeAppender( loggerName + ".appender", new StringWriter(), "%m" );
    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( appender, LogManager.getLogger( loggerName ), Level.INFO, null ) ) {
      assertEquals( Level.INFO, loggerConfig.getLevel() );
      assertFalse( loggerConfig.isAdditive() );
    }

    try {
      assertEquals( Level.ERROR, loggerConfig.getLevel() );
      assertTrue( loggerConfig.isAdditive() );
    } finally {
      configuration.removeLogger( loggerName );
      context.updateLoggers();
    }
  }

  @Test
  void addAppenderWithLevelRestoresAnExistingLoggerOnlyAfterTheLastRegistrationCloses() {
    String loggerName = "org.pentaho.test.overlapping." + UUID.randomUUID();
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig loggerConfig = new LoggerConfig( loggerName, Level.ERROR, true );
    configuration.addLogger( loggerName, loggerConfig );
    context.updateLoggers();

    Appender firstAppender = LogUtil.makeAppender( loggerName + ".first", new StringWriter(), "%m" );
    Appender secondAppender = LogUtil.makeAppender( loggerName + ".second", new StringWriter(), "%m" );
    LogUtil.AppenderRegistration firstRegistration =
      LogUtil.addAppenderWithLevel( firstAppender, LogManager.getLogger( loggerName ), Level.DEBUG, null );
    LogUtil.AppenderRegistration secondRegistration =
      LogUtil.addAppenderWithLevel( secondAppender, LogManager.getLogger( loggerName ), Level.INFO, null );

    try {
      assertEquals( Level.DEBUG, loggerConfig.getLevel() );

      firstRegistration.close();

      assertEquals( Level.INFO, loggerConfig.getLevel() );
      assertFalse( loggerConfig.isAdditive() );

      secondRegistration.close();

      assertEquals( Level.ERROR, loggerConfig.getLevel() );
      assertTrue( loggerConfig.isAdditive() );
    } finally {
      firstRegistration.close();
      secondRegistration.close();
      configuration.removeLogger( loggerName );
      context.updateLoggers();
    }
  }

  @Test
  void addAppenderWithLevelDoesNotPropagateToParentAppenders() {
    String parentLoggerName = "org.pentaho.test.parent." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".child";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig parentLoggerConfig = new LoggerConfig( parentLoggerName, Level.INFO, true );
    StringWriter parentOutput = new StringWriter();
    Appender parentAppender = LogUtil.makeAppender( parentLoggerName + ".appender", parentOutput, "%m" );
    parentAppender.start();
    configuration.addAppender( parentAppender );
    parentLoggerConfig.addAppender( parentAppender, Level.INFO, null );
    configuration.addLogger( parentLoggerName, parentLoggerConfig );
    context.updateLoggers();

    StringWriter childOutput = new StringWriter();
    Appender childAppender = LogUtil.makeAppender( loggerName + ".appender", childOutput, "%m" );
    Logger logger = LogManager.getLogger( loggerName );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( childAppender, logger, Level.INFO, null ) ) {
      logger.info( "application_123456789_0002" );

      assertEquals( "application_123456789_0002", childOutput.toString() );
      assertEquals( "", parentOutput.toString() );
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      configuration.removeLogger( parentLoggerName );
      configuration.getAppenders().remove( parentAppender.getName() );
      parentAppender.stop();
      context.updateLoggers();
    }

    assertTrue( parentLoggerConfig.isAdditive() );
  }

  @Test
  void addAppenderWithLevelHonoringAncestorsDoesNotPropagateToRootWhenNoAncestorIsConfigured() {
    String loggerName = "org.pentaho.test.noancestor." + UUID.randomUUID();
    Logger logger = LogManager.getLogger( loggerName );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    StringWriter output = new StringWriter();
    Appender appender = LogUtil.makeAppender( loggerName + ".appender", output, "%m" );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( appender, logger, Level.DEBUG, null, true ) ) {
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );
    }

    assertFalse( configuration.getLoggers().containsKey( loggerName ) );
  }

  @Test
  void addAppenderWithLevelHonoringAncestorsPropagatesToAConfiguredAncestor() {
    String parentLoggerName = "org.pentaho.test.honor." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".child.grandchild";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig parentLoggerConfig = new LoggerConfig( parentLoggerName, Level.DEBUG, false );
    StringWriter parentOutput = new StringWriter();
    Appender parentAppender = LogUtil.makeAppender( parentLoggerName + ".appender", parentOutput, "%m" );
    parentAppender.start();
    configuration.addAppender( parentAppender );
    parentLoggerConfig.addAppender( parentAppender, Level.DEBUG, null );
    configuration.addLogger( parentLoggerName, parentLoggerConfig );
    context.updateLoggers();

    StringWriter childOutput = new StringWriter();
    Appender childAppender = LogUtil.makeAppender( loggerName + ".appender", childOutput, "%m" );
    Logger logger = LogManager.getLogger( loggerName );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( childAppender, logger, Level.DEBUG, null, true ) ) {
      logger.debug( "mondrian_event" );

      assertEquals( "mondrian_event", childOutput.toString() );
      assertEquals( "mondrian_event", parentOutput.toString() );
      assertTrue( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      configuration.removeLogger( parentLoggerName );
      configuration.getAppenders().remove( parentAppender.getName() );
      parentAppender.stop();
      context.updateLoggers();
    }

    assertFalse( configuration.getLoggers().containsKey( loggerName ) );
  }

  @Test
  void addAppenderWithLevelHonoringAncestorsKeepsAnExistingNonAdditiveLoggerNonAdditive() {
    String parentLoggerName = "org.pentaho.test.keep." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".sql";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig parentLoggerConfig = new LoggerConfig( parentLoggerName, Level.DEBUG, false );
    StringWriter parentOutput = new StringWriter();
    Appender parentAppender = LogUtil.makeAppender( parentLoggerName + ".appender", parentOutput, "%m" );
    parentAppender.start();
    configuration.addAppender( parentAppender );
    parentLoggerConfig.addAppender( parentAppender, Level.DEBUG, null );
    configuration.addLogger( parentLoggerName, parentLoggerConfig );
    LoggerConfig childLoggerConfig = new LoggerConfig( loggerName, Level.ERROR, false );
    configuration.addLogger( loggerName, childLoggerConfig );
    context.updateLoggers();

    StringWriter childOutput = new StringWriter();
    Appender childAppender = LogUtil.makeAppender( loggerName + ".appender", childOutput, "%m" );
    Logger logger = LogManager.getLogger( loggerName );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( childAppender, logger, Level.DEBUG, null, true ) ) {
      logger.debug( "sql_event" );

      assertEquals( "sql_event", childOutput.toString() );
      assertEquals( "", parentOutput.toString() );
      assertFalse( childLoggerConfig.isAdditive() );
    } finally {
      configuration.removeLogger( loggerName );
      configuration.removeLogger( parentLoggerName );
      configuration.getAppenders().remove( parentAppender.getName() );
      parentAppender.stop();
      context.updateLoggers();
    }
  }

  @Test
  void addAppenderWithLevelHonoringAncestorsIgnoresAncestorsCreatedByActiveRegistrations() {
    String parentLoggerName = "org.pentaho.test.temporary." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".child";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    StringWriter parentOutput = new StringWriter();
    StringWriter childOutput = new StringWriter();
    Appender parentAppender = LogUtil.makeAppender( parentLoggerName + ".appender", parentOutput, "%m" );
    Appender childAppender = LogUtil.makeAppender( loggerName + ".appender", childOutput, "%m" );

    LogUtil.AppenderRegistration parentRegistration =
      LogUtil.addAppenderWithLevel( parentAppender, LogManager.getLogger( parentLoggerName ), Level.DEBUG, null,
        true );
    LogUtil.AppenderRegistration childRegistration =
      LogUtil.addAppenderWithLevel( childAppender, LogManager.getLogger( loggerName ), Level.DEBUG, null, true );
    try {
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );

      // closing the parent first must not leave the child forwarding events to the root logger
      parentRegistration.close();
      assertFalse( configuration.getLoggers().containsKey( parentLoggerName ) );
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      childRegistration.close();
      parentRegistration.close();
    }

    assertFalse( configuration.getLoggers().containsKey( loggerName ) );
  }

  @Test
  void overlappingRegistrationsOnTheSameLoggerUseTheStrictestPropagationPolicy() {
    String parentLoggerName = "org.pentaho.test.overlap." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".child";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig parentLoggerConfig = new LoggerConfig( parentLoggerName, Level.DEBUG, false );
    StringWriter parentOutput = new StringWriter();
    Appender parentAppender = LogUtil.makeAppender( parentLoggerName + ".appender", parentOutput, "%m" );
    parentAppender.start();
    configuration.addAppender( parentAppender );
    parentLoggerConfig.addAppender( parentAppender, Level.DEBUG, null );
    configuration.addLogger( parentLoggerName, parentLoggerConfig );
    context.updateLoggers();

    Logger logger = LogManager.getLogger( loggerName );
    Appender honoring = LogUtil.makeAppender( loggerName + ".honoring", new StringWriter(), "%m" );
    Appender strict = LogUtil.makeAppender( loggerName + ".strict", new StringWriter(), "%m" );

    LogUtil.AppenderRegistration honoringRegistration =
      LogUtil.addAppenderWithLevel( honoring, logger, Level.DEBUG, null, true );
    LogUtil.AppenderRegistration strictRegistration = null;
    try {
      assertTrue( configuration.getLoggers().get( loggerName ).isAdditive() );

      // a later registration that does not honor ancestors makes the logger isolated
      strictRegistration = LogUtil.addAppenderWithLevel( strict, logger, Level.DEBUG, null, false );
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );

      // once it closes, the remaining registration gets its own policy back
      strictRegistration.close();
      strictRegistration = null;
      assertTrue( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      if ( strictRegistration != null ) {
        strictRegistration.close();
      }
      honoringRegistration.close();
      configuration.removeLogger( parentLoggerName );
      configuration.getAppenders().remove( parentAppender.getName() );
      parentAppender.stop();
      context.updateLoggers();
    }
  }

  @Test
  void overlappingRegistrationsDoNotForwardToAncestorsAfterTheHonoringOneCloses() {
    String parentLoggerName = "org.pentaho.test.overlap2." + UUID.randomUUID();
    String loggerName = parentLoggerName + ".child";
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    configuration.addLogger( parentLoggerName, new LoggerConfig( parentLoggerName, Level.DEBUG, false ) );
    context.updateLoggers();

    Logger logger = LogManager.getLogger( loggerName );
    Appender honoring = LogUtil.makeAppender( loggerName + ".honoring", new StringWriter(), "%m" );
    Appender strict = LogUtil.makeAppender( loggerName + ".strict", new StringWriter(), "%m" );

    LogUtil.AppenderRegistration honoringRegistration =
      LogUtil.addAppenderWithLevel( honoring, logger, Level.DEBUG, null, true );
    LogUtil.AppenderRegistration strictRegistration =
      LogUtil.addAppenderWithLevel( strict, logger, Level.DEBUG, null, false );
    try {
      // the first (honoring) registration closes while the strict one remains: it must not inherit propagation
      honoringRegistration.close();
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      strictRegistration.close();
      honoringRegistration.close();
      configuration.removeLogger( parentLoggerName );
      context.updateLoggers();
    }
  }

  @Test
  void addAppenderWithLevelHonoringAncestorsStillForwardsOriginalSeverityToTheRootLogger() {
    String loggerName = "org.pentaho.test.severity." + UUID.randomUUID();
    Logger logger = LogManager.getLogger( loggerName );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig rootConfig = configuration.getRootLogger();
    Level originalRootLevel = rootConfig.getLevel();
    StringWriter rootOutput = new StringWriter();
    Appender rootAppender = LogUtil.makeAppender( loggerName + ".root", rootOutput, "%p:%m;" );
    rootAppender.start();
    configuration.addAppender( rootAppender );
    rootConfig.addAppender( rootAppender, null, null );
    rootConfig.setLevel( Level.ERROR );
    context.updateLoggers();

    StringWriter output = new StringWriter();
    Appender appender = LogUtil.makeAppender( loggerName + ".appender", output, "%p:%m;" );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( appender, logger, Level.DEBUG, null, true ) ) {
      logger.debug( "d" );
      logger.warn( "w" );
      logger.error( "e" );

      // the registration sees everything it asked for
      assertEquals( "DEBUG:d;WARN:w;ERROR:e;", output.toString() );
      // the root logger only gets what it would have received without the registration (ERROR and above)
      assertEquals( "ERROR:e;", rootOutput.toString() );
      assertFalse( configuration.getLoggers().get( loggerName ).isAdditive() );
    } finally {
      rootConfig.removeAppender( rootAppender.getName() );
      rootConfig.setLevel( originalRootLevel );
      configuration.getAppenders().remove( rootAppender.getName() );
      rootAppender.stop();
      context.updateLoggers();
    }
  }

  @Test
  void addAppenderWithLevelWithoutHonoringAncestorsDoesNotForwardAnythingToTheRootLogger() {
    String loggerName = "org.pentaho.test.severity.strict." + UUID.randomUUID();
    Logger logger = LogManager.getLogger( loggerName );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    LoggerConfig rootConfig = configuration.getRootLogger();
    Level originalRootLevel = rootConfig.getLevel();
    StringWriter rootOutput = new StringWriter();
    Appender rootAppender = LogUtil.makeAppender( loggerName + ".root", rootOutput, "%p:%m;" );
    rootAppender.start();
    configuration.addAppender( rootAppender );
    rootConfig.addAppender( rootAppender, null, null );
    rootConfig.setLevel( Level.ERROR );
    context.updateLoggers();

    Appender appender = LogUtil.makeAppender( loggerName + ".appender", new StringWriter(), "%p:%m;" );

    try ( LogUtil.AppenderRegistration ignored =
            LogUtil.addAppenderWithLevel( appender, logger, Level.DEBUG, null ) ) {
      logger.error( "e" );
      assertEquals( "", rootOutput.toString() );
    } finally {
      rootConfig.removeAppender( rootAppender.getName() );
      rootConfig.setLevel( originalRootLevel );
      configuration.getAppenders().remove( rootAppender.getName() );
      rootAppender.stop();
      context.updateLoggers();
    }
  }

  @Test
  void removeAppenderUnregistersAppenderFromConfiguration() {
    String loggerName = "org.pentaho.test.remove." + UUID.randomUUID();
    Logger logger = LogManager.getLogger( loggerName );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    Appender appender = LogUtil.makeAppender( loggerName + ".appender", new StringWriter(), "%m" );

    LogUtil.addAppender( appender, logger, Level.INFO );
    assertTrue( configuration.getAppenders().containsKey( appender.getName() ) );

    LogUtil.removeAppender( appender, logger );

    assertFalse( configuration.getAppenders().containsKey( appender.getName() ) );
  }

  @Test
  void removeAppenderStopsOnlyAfterLastLoggerDetaches() {
    String loggerName = "org.pentaho.test.remove.shared." + UUID.randomUUID();
    Logger firstLogger = LogManager.getLogger( loggerName + ".first" );
    Logger secondLogger = LogManager.getLogger( loggerName + ".second" );
    LoggerContext context = (LoggerContext) LogManager.getContext( false );
    Configuration configuration = context.getConfiguration();
    Appender appender = LogUtil.makeAppender( loggerName + ".appender", new StringWriter(), "%m" );

    LogUtil.addAppender( appender, firstLogger, Level.INFO );
    LogUtil.addAppender( appender, secondLogger, Level.INFO );

    LogUtil.removeAppender( appender, firstLogger );

    assertTrue( configuration.getAppenders().containsKey( appender.getName() ) );
    assertTrue( configuration.getLoggerConfig( secondLogger.getName() ).getAppenders()
      .containsKey( appender.getName() ) );

    LogUtil.removeAppender( appender, secondLogger );

    assertFalse( configuration.getAppenders().containsKey( appender.getName() ) );
  }
}