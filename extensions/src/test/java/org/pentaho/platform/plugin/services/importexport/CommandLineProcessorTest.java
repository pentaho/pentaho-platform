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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.media.multipart.FormDataMultiPart;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.apache.commons.cli.UnrecognizedOptionException;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.reflect.FieldUtils;
import org.junit.runners.MethodSorters;
import org.junit.BeforeClass;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.junit.Assert;
import org.junit.FixMethodOrder;

import org.mockito.MockedStatic;
import org.pentaho.platform.engine.core.output.MultiOutputStream;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.plugin.services.messages.Messages;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.platform.plugin.services.importexport.CommandLineProcessor.RequestType;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.nullable;
import static org.mockito.Mockito.when;


@FixMethodOrder( MethodSorters.NAME_ASCENDING )
public class CommandLineProcessorTest extends Assert {

  private static final PrintStream CONSOLE_OUT = System.out;
  private static final ByteArrayOutputStream CONSOLE_BUFFER = new ByteArrayOutputStream();
  private static boolean brokenConstructor = false;

  private static final String[] ARGS_INVALID = {
    "--import",
    "--url=http://localhost:8080/pentaho",
    "--username=admin",
    "--password=password",
    "-charset=UTF-8",
    "--path=/home/admin/2w",
    "--file-path=D:/test.zip",
    "--overwrite=true",
    "--retainOwnership=true",
    "--permission=false"
  };

  @BeforeClass
  public static void setUp() throws Exception {
    OutputStream multiOut = new MultiOutputStream( new OutputStream[] { CONSOLE_BUFFER, CONSOLE_OUT } );

    PrintStream ps = new PrintStream( multiOut );
    System.setOut( ps );
  }

  @AfterClass
  public static void tearDown() throws Exception {
    System.setOut( CONSOLE_OUT );
  }

  @Before
  public void before() {
    CONSOLE_BUFFER.reset();
  }

  private void testRequestType( String keyKey, String nameKey, RequestType rt ) throws ParseException {
    CommandLineProcessor clp = createCommandLineProcessor( keyKey, nameKey );
    assertEquals( rt, clp.getRequestType() );
  }

  private CommandLineProcessor createCommandLineProcessor( String keyKey, String nameKey ) throws ParseException {
    return new CommandLineProcessor( new String[] { getOption( "-", keyKey ), getOption( "--", nameKey ) } );
  }

  private String getOption( String key ) {
    return getOption( "", key );
  }

  private String getOption( String prefix, String key ) {
    if ( key == null ) {
      return "";
    }
    return prefix + key;
  }

  @Test
  public void get001ConstructorTest() throws ParseException {
    try {
      testRequestType( "h", null, RequestType.HELP );
      testRequestType( "rest", null, RequestType.REST );
      testRequestType( "backup", null, RequestType.BACKUP );
      testRequestType( "restore", null, RequestType.RESTORE );
      testRequestType( "i", null, RequestType.IMPORT );
      testRequestType( "e", null, RequestType.EXPORT );

      testRequestType( null, "help", RequestType.HELP );
      testRequestType( null, "rest", RequestType.REST );
      testRequestType( null, "backup", RequestType.BACKUP );
      testRequestType( null, "restore", RequestType.RESTORE );
      testRequestType( null, "import", RequestType.IMPORT );
      testRequestType( null, "export", RequestType.EXPORT );

      try {
        createCommandLineProcessor( null, null );
        fail();
      } catch ( ParseException e ) {
        // expected
      }

    } catch ( Exception e ) {
      brokenConstructor = true;
      throw e;
    }
  }

  private static void depensOnConstructor() {
    if ( brokenConstructor ) {
      throw new RuntimeException( "Constructor 'CommandLineProcessor' broken" );
    }
  }

  @Test
  public void describeThrowableListsTheCauseChainAndOmitsBlankMessages() throws Exception {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Throwable chain = new RuntimeException( "outer", new IllegalStateException( "  ", new ConnectException() ) );

    assertEquals( "RuntimeException: outer -> IllegalStateException -> ConnectException",
      commandLineProcessor.describeThrowable( chain ) );
    assertEquals( "", commandLineProcessor.describeThrowable( null ) );
  }

  @Test
  public void describeThrowableStopsAtCircularCauseChain() throws Exception {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Throwable first = new RuntimeException( "first" );
    Throwable second = new RuntimeException( "second", first );
    first.initCause( second );

    assertEquals( "RuntimeException: first -> RuntimeException: second",
      commandLineProcessor.describeThrowable( first ) );
  }

  // region BISERVER-15532 - HTTP 500 reporting for --restore

  private Response mockServerErrorResponse( MediaType mediaType, String body ) {
    Response response = mock( Response.class );
    when( response.getStatus() ).thenReturn( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode() );
    when( response.hasEntity() ).thenReturn( true );
    when( response.getMediaType() ).thenReturn( mediaType );
    when( response.readEntity( String.class ) ).thenReturn( body );
    return response;
  }

  @Test
  public void logResponseMessageAppendsCuratedPlainTextServerError() throws ParseException {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Response response = mockServerErrorResponse( MediaType.TEXT_PLAIN_TYPE, "the HTTP session expired" );

    commandLineProcessor.logResponseMessage( null, "/tmp/backup.zip", response, RequestType.RESTORE );

    String console = CONSOLE_BUFFER.toString();
    assertTrue( console.contains( "the HTTP session expired" ) );
    assertTrue( console.contains( "did not complete successfully" ) );
    assertEquals( serverErrorMessage( "CommandLineProcessor.ERROR_0012_SERVER_ERROR" ),
      CommandLineProcessor.getErrorMessage() );
  }

  private static String serverErrorMessage( String key ) {
    return Messages.getInstance().getErrorString( key, "restore" );
  }

  @Test
  public void logResponseMessageAppendsCuratedPlainTextServerErrorWithCharset() throws ParseException {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Response response =
      mockServerErrorResponse( MediaType.TEXT_PLAIN_TYPE.withCharset( "UTF-8" ), "the HTTP session expired" );

    commandLineProcessor.logResponseMessage( null, "/tmp/backup.zip", response, RequestType.RESTORE );

    String console = CONSOLE_BUFFER.toString();
    assertTrue( console.contains( "the HTTP session expired" ) );
    assertTrue( console.contains( "did not complete successfully" ) );
  }

  @Test
  public void logResponseMessageDropsContainerRenderedErrorPage() throws ParseException {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Response response =
      mockServerErrorResponse( MediaType.TEXT_HTML_TYPE, "<html><body><h1>HTTP Status 500</h1></body></html>" );

    commandLineProcessor.logResponseMessage( null, "/tmp/backup.zip", response, RequestType.RESTORE );

    String console = CONSOLE_BUFFER.toString();
    assertFalse( console.contains( "<html>" ) );
    assertFalse( console.contains( "HTTP Status 500" ) );
    assertFalse( console.contains( "The server reported the following error" ) );
    assertTrue( console.contains( "The server did not report a reason" ) );
    // The stored error message must not announce a server explanation that was not provided.
    assertEquals( serverErrorMessage( "CommandLineProcessor.ERROR_0014_SERVER_ERROR_NO_DETAIL" ),
      CommandLineProcessor.getErrorMessage() );
  }

  @Test
  public void logResponseMessageReportsServerErrorWithoutBody() throws ParseException {
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "restore", null );
    Response response = mock( Response.class );
    when( response.getStatus() ).thenReturn( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode() );
    when( response.hasEntity() ).thenReturn( false );

    commandLineProcessor.logResponseMessage( null, "/tmp/backup.zip", response, RequestType.RESTORE );

    assertTrue( CONSOLE_BUFFER.toString().contains( "The server did not report a reason" ) );
    assertEquals( serverErrorMessage( "CommandLineProcessor.ERROR_0014_SERVER_ERROR_NO_DETAIL" ),
      CommandLineProcessor.getErrorMessage() );
  }

  @Test
  public void logResponseMessageKeepsDatasourceDetailOnImportServerError() throws ParseException {
    // A datasource import failure is reported as HTTP 500 by data-access (see ResourceUtil and MetadataResource), and
    // its body carries the PlatformImportException status code. That diagnosis must survive the 500 handling.
    CommandLineProcessor commandLineProcessor = createCommandLineProcessor( "i", null );
    Response response = mockServerErrorResponse( MediaType.TEXT_PLAIN_TYPE,
      String.valueOf( PlatformImportException.PUBLISH_DATASOURCE_ERROR ) );

    commandLineProcessor.logResponseMessage( null, "/public", response, RequestType.IMPORT );

    String console = CONSOLE_BUFFER.toString();
    assertTrue( console.contains( Messages.getInstance()
      .getString( "CommandLineProcessor.DATASOURCE_IMPORT_CONNECTION_ERROR" ) ) );
    assertFalse( console.contains( "The server did not report a reason" ) );
  }

  // endregion

  @Test
  public void get002PrintHelpTest() throws IllegalAccessException {
    CommandLineProcessor.printHelp();

    String help = CONSOLE_BUFFER.toString();

    Options options = (Options) FieldUtils.readDeclaredStaticField( CommandLineProcessor.class, "options", true );
    @SuppressWarnings( "unchecked" )
    Collection<Option> optionCollection = options.getOptions();
    for ( Option option : optionCollection ) {
      if ( !help.contains( "-" + option.getOpt() ) ) {
        fail();
      }
    }
  }

  @Test
  public void get003WriteFiletest() throws Exception {
    String exception = "Throw exception on purpose to test the writeFile() method.";

    try ( MockedStatic<ClientBuilder> clientMock = mockStatic( ClientBuilder.class ) ) {
      Client mockClient = mock( Client.class );
      WebTarget mockWebTarget = mock( WebTarget.class );
      when( mockWebTarget.request( any( MediaType.class ) ) ).thenThrow( new RuntimeException( exception ) );
      when( mockClient.target( nullable( String.class ) ) ).thenReturn( mockWebTarget );
      clientMock.when( () -> ClientBuilder.newClient( any() ) ).thenReturn( mockClient );

      File file = File.createTempFile( "CommandLineProcessorTest", ".log" );

      String[] unknownHostUrl = {
        "--import",
        "--url=http://test/pentaho",
        "--username=admin",
        "--password=password",
        "--path=/test/test/test",
        "--file-path=" + file.getAbsolutePath(),
        "--logfile=" + file.getAbsolutePath()};

      //When an unknown host URL is used with an import, the private method writeFile() is called.
      CommandLineProcessor.main( unknownHostUrl );
      try {
        assertEquals( exception, FileUtils.readFileToString( file, StandardCharsets.UTF_8 ) );
      } finally {
        file.delete();
      }
      assertTrue( CONSOLE_BUFFER.toString().contains( exception ) );
    }
  }

  @Test
  public void importSendsConfiguredLogLevel() throws Exception {
    try ( MockedStatic<ClientBuilder> clientMock = mockStatic( ClientBuilder.class ) ) {
      Client mockClient = mock( Client.class );
      WebTarget mockWebTarget = mock( WebTarget.class );
      Invocation.Builder mockRequest = mock( Invocation.Builder.class );
      Response mockResponse = mock( Response.class );
      AtomicReference<String> requestLogLevel = new AtomicReference<>();
      when( mockClient.target( nullable( String.class ) ) ).thenReturn( mockWebTarget );
      when( mockWebTarget.request( any( MediaType.class ) ) ).thenReturn( mockRequest );
      when( mockRequest.accept( MediaType.TEXT_HTML_TYPE ) ).thenReturn( mockRequest );
      when( mockRequest.post( any( Entity.class ) ) ).thenAnswer( invocation -> {
        Entity entity = invocation.getArgument( 0 );
        FormDataMultiPart multipart = (FormDataMultiPart) entity.getEntity();
        requestLogLevel.set( multipart.getField( "logLevel" ).getValue() );
        return mockResponse;
      } );
      when( mockResponse.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
      when( mockResponse.hasEntity() ).thenReturn( false );
      clientMock.when( () -> ClientBuilder.newClient( any() ) ).thenReturn( mockClient );

      File file = File.createTempFile( "CommandLineProcessorTest", ".zip" );
      try {
        CommandLineProcessor.main( new String[] {
          "--import",
          "--url=http://test/pentaho",
          "--username=admin",
          "--password=password",
          "--path=/test",
          "--file-path=" + file.getAbsolutePath(),
          "--logLevel=DEBUG"
        } );

        assertEquals( "DEBUG", requestLogLevel.get() );
      } finally {
        file.delete();
      }
    }
  }

  @Test
  public void restoreReportsNotStartedWhenServerUnreachableBeforeSubmission() throws Exception {
    String log = runRestoreWithConnectionFailure( false );
    assertTrue( log, log.contains( "CommandLineProcessor.ERROR_0015" ) );
    assertFalse( log, log.contains( "CommandLineProcessor.ERROR_0013" ) );
    assertTrue( log, log.contains( "Connection refused" ) );
  }

  @Test
  public void restoreReportsUnknownOutcomeWhenConnectionLostAfterSubmission() throws Exception {
    String log = runRestoreWithConnectionFailure( true );
    assertTrue( log, log.contains( "CommandLineProcessor.ERROR_0013" ) );
    assertFalse( log, log.contains( "CommandLineProcessor.ERROR_0015" ) );
    assertTrue( log, log.contains( "Connection refused" ) );
  }

  /**
   * Runs {@code --restore} against a mocked client whose connection fails either during the authorization check that
   * precedes the upload, or on the upload itself, and returns what the CLI wrote to its log file.
   */
  private String runRestoreWithConnectionFailure( boolean failOnSubmission ) throws Exception {
    try ( MockedStatic<ClientBuilder> clientMock = mockStatic( ClientBuilder.class ) ) {
      Client mockClient = mock( Client.class );
      WebTarget mockWebTarget = mock( WebTarget.class );
      Invocation.Builder mockRequest = mock( Invocation.Builder.class );
      Response authorizedResponse = mock( Response.class );
      ProcessingException connectionFailure =
        new ProcessingException( new ConnectException( "Connection refused" ) );
      when( mockClient.target( nullable( String.class ) ) ).thenReturn( mockWebTarget );
      when( mockWebTarget.request() ).thenReturn( mockRequest );
      when( mockWebTarget.request( nullable( String.class ) ) ).thenReturn( mockRequest );
      when( authorizedResponse.readEntity( String.class ) ).thenReturn( "true" );
      if ( failOnSubmission ) {
        when( mockRequest.get() ).thenReturn( authorizedResponse );
        when( mockRequest.post( any( Entity.class ) ) ).thenThrow( connectionFailure );
      } else {
        when( mockRequest.get() ).thenThrow( connectionFailure );
      }
      clientMock.when( () -> ClientBuilder.newClient( any() ) ).thenReturn( mockClient );

      File backup = File.createTempFile( "CommandLineProcessorTest", ".zip" );
      File logFile = File.createTempFile( "CommandLineProcessorTest", ".log" );
      try {
        CommandLineProcessor.main( new String[] {
          "--restore",
          "--url=http://test/pentaho",
          "--username=admin",
          "--password=test",
          "--file-path=" + backup.getAbsolutePath(),
          "--overwrite=true",
          "--logfile=" + logFile.getAbsolutePath()
        } );
        return FileUtils.readFileToString( logFile, StandardCharsets.UTF_8 );
      } finally {
        backup.delete();
        logFile.delete();
      }
    }
  }

  @Test
  public void restoreSendsRetainOwnershipFalseByDefault() throws Exception {
    assertEquals( "false", runRestoreCapturingRetainOwnership() );
  }

  @Test
  public void restoreSendsRetainOwnershipFalseWhenRequested() throws Exception {
    assertEquals( "false", runRestoreCapturingRetainOwnership( "--retainOwnership=false" ) );
  }

  @Test
  public void restoreSendsRetainOwnershipTrueWhenRequested() throws Exception {
    assertEquals( "true", runRestoreCapturingRetainOwnership( "--retainOwnership=true" ) );
  }

  /**
   * Runs {@code --restore} against a mocked server and returns the {@code retainOwnership} field of the upload.
   */
  private String runRestoreCapturingRetainOwnership( String... extraArgs ) throws Exception {
    try ( MockedStatic<ClientBuilder> clientMock = mockStatic( ClientBuilder.class ) ) {
      Client mockClient = mock( Client.class );
      WebTarget mockWebTarget = mock( WebTarget.class );
      Invocation.Builder mockRequest = mock( Invocation.Builder.class );
      Response authorizedResponse = mock( Response.class );
      Response restoreResponse = mock( Response.class );
      AtomicReference<String> retainOwnership = new AtomicReference<>();
      when( mockClient.target( nullable( String.class ) ) ).thenReturn( mockWebTarget );
      when( mockWebTarget.request() ).thenReturn( mockRequest );
      when( mockWebTarget.request( nullable( String.class ) ) ).thenReturn( mockRequest );
      when( authorizedResponse.readEntity( String.class ) ).thenReturn( "true" );
      when( mockRequest.get() ).thenReturn( authorizedResponse );
      when( mockRequest.post( any( Entity.class ) ) ).thenAnswer( invocation -> {
        Entity entity = invocation.getArgument( 0 );
        FormDataMultiPart multipart = (FormDataMultiPart) entity.getEntity();
        retainOwnership.set( (String) multipart.getField( "retainOwnership" ).getEntity() );
        return restoreResponse;
      } );
      when( restoreResponse.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
      when( restoreResponse.hasEntity() ).thenReturn( false );
      clientMock.when( () -> ClientBuilder.newClient( any() ) ).thenReturn( mockClient );

      File backup = File.createTempFile( "CommandLineProcessorTest", ".zip" );
      File logFile = File.createTempFile( "CommandLineProcessorTest", ".log" );
      try {
        List<String> args = new ArrayList<>( Arrays.asList(
          "--restore",
          "--url=http://test/pentaho",
          "--username=admin",
          "--password=password",
          "--file-path=" + backup.getAbsolutePath(),
          "--overwrite=true",
          "--logfile=" + logFile.getAbsolutePath() ) );
        args.addAll( Arrays.asList( extraArgs ) );
        CommandLineProcessor.main( args.toArray( new String[ 0 ] ) );
        return retainOwnership.get();
      } finally {
        backup.delete();
        logFile.delete();
      }
    }
  }

  @Test
  public void get004GetOptionValueTest() throws ParseException {
    depensOnConstructor();

    String requestType = getOption( "-", "i" );
    String shortOption = getOption( "u" );
    String longOption = getOption( "username" );

    CommandLineProcessor clp = new CommandLineProcessor( new String[] { requestType, "-" + shortOption + "=value" } );
    assertEquals( "value", clp.getOptionValue( shortOption, false, true ) );
    assertEquals( "value", clp.getOptionValue( longOption, false, true ) );
    assertNull( clp.getOptionValue( "wrongKey", false, true ) );
    try {
      assertNull( clp.getOptionValue( "wrongKey", true, true ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    try {
      assertNull( clp.getOptionValue( "wrongKey", false, false ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    assertEquals( "value", clp.getOptionValue( longOption, false, true ) );
    assertNull( clp.getOptionValue( "wrongKey", false, true ) );
    try {
      assertNull( clp.getOptionValue( "wrongKey", true, true ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }

    try {
      assertNull( clp.getOptionValue( "wrongKey", false, false ) );
      fail();
    } catch ( ParseException e ) {
      // expected
    }
  }

  @Test
  public void testInvalidCharset() throws Exception {
    CommandLineProcessor.main( ARGS_INVALID );
    Assert.assertEquals( IllegalArgumentException.class, CommandLineProcessor.getException().getClass() );
  }

  @Test
  public void testInvalidArgument1() throws Exception {
    String[] invalid = { "--import", "--foo=wibble" };
    CommandLineProcessor.main( invalid );
    Assert.assertEquals( UnrecognizedOptionException.class, CommandLineProcessor.getException().getClass() );
  }

  @Test
  public void testInvalidArgument2() throws Exception {
    String[] invalid = { "--import", "-boo=foo" };
    CommandLineProcessor.main( invalid );
    Assert.assertEquals( UnrecognizedOptionException.class, CommandLineProcessor.getException().getClass() );
  }

  /**
   * The CLI failure messages are rendered through {@link java.text.MessageFormat}, where a single apostrophe starts a
   * quoted section: an unescaped {@code '} (common in French and Italian) silently drops the {@code {0}} argument. Every
   * shipped locale must substitute the argument.
   */
  @Test
  public void cliFailureMessagesSubstituteTheirArgumentInEveryLocale() {
    String[] keys = { "CommandLineProcessor.ERROR_0012_SERVER_ERROR",
      "CommandLineProcessor.ERROR_0013_RESTORE_CONNECTION_LOST",
      "CommandLineProcessor.ERROR_0014_SERVER_ERROR_NO_DETAIL",
      "CommandLineProcessor.ERROR_0015_RESTORE_NOT_STARTED" };
    String[] locales = { "en", "cn", "de", "es", "fr", "it", "ja", "nl", "pt", "zh_CN" };
    String argument = "argument-marker";
    try {
      for ( String locale : locales ) {
        LocaleHelper.setThreadLocaleBase( LocaleHelper.parseLocale( locale ) );
        for ( String key : keys ) {
          String message = Messages.getInstance().getString( key, argument );
          String context = locale + " " + key + ": " + message;
          assertFalse( context, message.startsWith( "!" ) );
          assertTrue( context, message.contains( argument ) );
          assertFalse( context, message.contains( "{0}" ) );
        }
      }
    } finally {
      LocaleHelper.setThreadLocaleBase( null );
    }
  }

  /**
   * The {@code --retainOwnership} help text must describe both values in every shipped locale, the translated locales
   * must not fall back to English, and since the help text is printed without {@link java.text.MessageFormat} it must
   * not contain escaped (doubled) apostrophes.
   */
  @Test
  public void retainOwnershipDescriptionDocumentsBothValuesInEveryLocale() {
    String key = "CommandLineProcessor.INFO_OPTION_RETAIN_OWNERSHIP_DESCRIPTION";
    String[] locales = { "en", "cn", "de", "es", "fr", "it", "ja", "nl", "pt", "zh_CN" };
    List<String> translated = Arrays.asList( "cn", "de", "fr", "ja", "zh_CN" );
    try {
      LocaleHelper.setThreadLocaleBase( LocaleHelper.parseLocale( "en" ) );
      String english = Messages.getInstance().getString( key );
      for ( String locale : locales ) {
        LocaleHelper.setThreadLocaleBase( LocaleHelper.parseLocale( locale ) );
        String message = Messages.getInstance().getString( key );
        String context = locale + ": " + message;
        assertFalse( context, message.startsWith( "!" ) );
        assertTrue( context, message.contains( "(true)" ) );
        assertTrue( context, message.contains( "(false" ) );
        assertFalse( context, message.contains( "''" ) );
        if ( translated.contains( locale ) ) {
          assertNotEquals( context, english, message );
        }
      }
    } finally {
      LocaleHelper.setThreadLocaleBase( null );
    }
  }
}
