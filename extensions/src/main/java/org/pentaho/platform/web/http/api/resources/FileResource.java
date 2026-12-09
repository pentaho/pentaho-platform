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



package org.pentaho.platform.web.http.api.resources;

import com.google.common.annotations.VisibleForTesting;
import com.google.gwt.safehtml.shared.SafeHtmlBuilder;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.apache.commons.io.IOUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.codehaus.enunciate.Facet;
import org.codehaus.enunciate.jaxrs.ResponseCode;
import org.codehaus.enunciate.jaxrs.StatusCodes;
import org.dom4j.Document;
import org.dom4j.DocumentException;
import org.dom4j.Element;
import org.dom4j.io.SAXReader;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IContentGenerator;
import org.pentaho.platform.api.engine.IParameterProvider;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.PentahoAccessControlException;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.Converter;
import org.pentaho.platform.api.repository2.unified.IRepositoryContentConverterHandler;
import org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclAceDto;
import org.pentaho.platform.engine.core.output.SimpleOutputHandler;
import org.pentaho.platform.engine.core.solution.SimpleParameterProvider;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.api.importexport.ExportException;
import org.pentaho.platform.plugin.services.importexport.Exporter;
import org.pentaho.platform.repository.RepositoryDownloadWhitelist;
import org.pentaho.platform.repository.RepositoryFilenameUtils;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.TreeNodeFilterSpec;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.pentaho.platform.repository2.unified.webservices.DefaultUnifiedRepositoryWebService;
import org.pentaho.platform.repository2.unified.webservices.FileVersioningConfiguration;
import org.pentaho.platform.api.repository2.unified.webservices.LocaleMapDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileTreeDto;
import org.pentaho.platform.api.repository2.unified.webservices.StringKeyStringValueDto;
import org.pentaho.platform.api.repository2.unified.webservices.LocaleMapDtoWrapper;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDtoWrapper;
import org.pentaho.platform.api.repository2.unified.webservices.StringKeyStringValueDtoWrapper;
import org.pentaho.platform.security.policy.rolebased.actions.PublishAction;
import org.pentaho.platform.util.xml.XMLParserFactoryProducer;
import org.pentaho.platform.web.http.api.resources.services.FileService;
import org.pentaho.platform.web.http.api.resources.utils.FileUtils;
import org.pentaho.platform.web.http.api.resources.utils.SystemUtils;
import org.pentaho.platform.web.http.messages.Messages;
import org.pentaho.platform.web.servlet.HttpMimeTypeListener;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import jakarta.ws.rs.ext.ContextResolver;
import jakarta.ws.rs.ext.Providers;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Unmarshaller;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.stream.StreamSource;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.channels.IllegalSelectorException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidParameterException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * This service provides methods for listing, creating, downloading, uploading, and removal of files.
 */
@Path( "/repo/files/" )
public class FileResource extends AbstractJaxRSResource {

  private static final String INVALID_SECURITY_PRINCIPAL_CHARACTERS = "[#,+\"\\\\<>]";
  private static final Pattern INVALID_SECURITY_PRINCIPAL_PATTERN = Pattern.compile( INVALID_SECURITY_PRINCIPAL_CHARACTERS );

  public static final String APPLICATION_ZIP = "application/zip";
  public static final String REPOSITORY_ADMIN_USERNAME = "pentahoRepoAdmin";

  protected static final Log logger = LogFactory.getLog( FileResource.class );

  protected FileService fileService;

  protected RepositoryDownloadWhitelist whitelist;

  protected static IUnifiedRepository repository;

  protected static DefaultUnifiedRepositoryWebService repoWs;

  protected static IAuthorizationPolicy policy;

  private @Context
  Providers providers;

  IRepositoryContentConverterHandler converterHandler;
  Map<String, Converter> converters;

  protected IPlatformMimeResolver mimeResolver;

  public FileResource() {
    fileService = new FileService();
  }

  public FileResource( HttpServletResponse httpServletResponse ) {
    this();
    this.httpServletResponse = httpServletResponse;
  }

  public static String idToPath( String pathId ) {
    return FileUtils.idToPath( pathId );
  }

  /**
   * Performs a system back up of the Pentaho system. This includes content, schedules, users, roles, datasources, and the metastore.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/backup
   * </p>

   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      Encrypted file stream
   *    </pre>
   */
  @POST
  @Path( "/backup" )
  @Consumes( MediaType.APPLICATION_FORM_URLENCODED )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully exported the existing Pentaho System" ),
      @ResponseCode( code = 400, condition = "User has provided a invalid file path" ),
      @ResponseCode( code = 403, condition = "User does not have administrative permissions" ),
      @ResponseCode( code = 500, condition = "Failure to complete the export." )} )
  public Response systemBackup( final MultivaluedMap<String, String> formParams ) {
    FileService.DownloadFileWrapper wrapper;
    try {
      wrapper = fileService.systemBackup( formParams.getFirst( "logFile" ), formParams
          .getFirst( "logLevel" ), formParams.getFirst( "outputFile" ) );
      return buildZipOkResponse( wrapper );
    } catch ( IllegalArgumentException iae ) {
      throw new WebApplicationException( iae, Response.Status.BAD_REQUEST );
    } catch ( IOException e ) {
      throw new WebApplicationException( e, Response.Status.INTERNAL_SERVER_ERROR );
    } catch ( ExportException e ) {
      throw new WebApplicationException( e, Response.Status.INTERNAL_SERVER_ERROR );
    } catch ( SecurityException e ) {
      throw new WebApplicationException( e, Response.Status.FORBIDDEN );
    }
  }

  /**
   * Performs a system restore of the Pentaho system. This includes content, schedules, users, roles, datasources, and
   * the metastore.
   * <p/>
   * <p><b>Example Request:</b><br /> POST pentaho/api/repo/files/systemRestore </p>
   * <p>
   * Import failures return HTTP 500. When the failure is a session expiration during a long-running restore, the
   * actionable server explanation is returned as a plain-text response body; every other import failure returns an
   * empty body so that internal detail is not disclosed.
   * </p>
   *
   * @param fileUpload The zip file generated using the backup endpoint, used to do a full system restore.
   * @param overwriteFile Whether existing repository files should be overwritten.
   * @param applyAclSettings Whether access-control settings from the backup should be applied.
   * @param overwriteAclSettings Whether existing access-control settings should be overwritten.
   * @param retainOwnership Whether to keep the owner currently in the repository ("true"), or set the owner recorded in
   *                        the backup ("false"). Defaults to "false", so restored objects keep their original owner.
   * @param logFile The server-side restore-log destination.
   * @param logLevel The repository import log level.
   * @param backupBundlePath The original path or name of the uploaded backup bundle.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @POST
  @Path( "/systemRestore" )
  @Consumes( MediaType.MULTIPART_FORM_DATA )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully imported the Pentaho System" ),
      @ResponseCode( code = 400, condition = "User has provided a invalid file path" ),
      @ResponseCode( code = 403, condition = "User does not have administrative permissions" ),
      @ResponseCode( code = 500, condition = "Failure to complete the import." )} )
  public Response systemRestore( @FormDataParam( "fileUpload" ) InputStream fileUpload, @FormDataParam( "overwriteFile" ) String overwriteFile,
                                 @FormDataParam( "applyAclSettings" ) String applyAclSettings, @FormDataParam( "overwriteAclSettings" ) String overwriteAclSettings,
                                 @FormDataParam( "retainOwnership" ) String retainOwnership,
                                 @FormDataParam( "logFile" ) String logFile, @FormDataParam( "logLevel" ) String logLevel, @FormDataParam( "backupBundlePath" ) String backupBundlePath ) {
    try {
      fileService.systemRestore( fileUpload, overwriteFile, applyAclSettings, overwriteAclSettings, retainOwnership,
        logFile, logLevel, backupBundlePath );
      return Response.ok().build();
    } catch ( IllegalArgumentException iae ) {
      throw new WebApplicationException( iae, Response.Status.BAD_REQUEST );
    } catch ( PlatformImportException e ) {
      throw new WebApplicationException( e, buildRestoreFailureResponse( e ) );
    } catch ( SecurityException e ) {
      throw new WebApplicationException( e, Response.Status.FORBIDDEN );
    }
  }

  /**
   * Builds the error response for a failed system restore.
   * <p>
   * Only {@link PlatformImportException#SESSION_EXPIRED} carries a curated, user-facing explanation, so only that
   * message is echoed to the client. Every other import failure keeps the historical empty-bodied 500 so that internal
   * detail such as repository paths is not disclosed. The explicit media type is required because the import/export
   * command line requests with {@code Accept: multipart/form-data}, and it matches the {@code text/plain} rendering
   * that {@code com.pentaho.problemdetails.mappers.ServiceExceptionHandler} applies to HTTP 500 responses. The charset is
   * declared because the message is localized (for example Japanese or Chinese) and {@code text/plain} has no default
   * charset that every client agrees on.
   *
   * @param e the import failure raised by the restore
   * @return the response to send to the client
   */
  protected Response buildRestoreFailureResponse( PlatformImportException e ) {
    if ( e.getErrorStatus() != PlatformImportException.SESSION_EXPIRED ) {
      return Response.status( Response.Status.INTERNAL_SERVER_ERROR ).build();
    }

    return Response.status( Response.Status.INTERNAL_SERVER_ERROR )
      .type( MediaType.TEXT_PLAIN_TYPE.withCharset( StandardCharsets.UTF_8.name() ) )
      .entity( e.getLocalizedMessage() )
      .build();
  }

  /**
   * Move a list of files to the user's trash folder.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/delete
   * </p>
   * <p>
   * Important Note: This end-point is not intended for concurrent execution by the
   * same user or session. It facilitates the User Console deletion UI, and should
   * not be used in a manner inconsistent with how that UI operates.
   *
   * @param params Comma separated list of the files to be moved to trash folder.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @PUT
  @Path( "/delete" )
  @Consumes( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully moved file to trash." ),
      @ResponseCode( code = 500, condition = "Failure move the file to the trash." )} )
  public Response doDeleteFiles( String params ) {
    try {
      fileService.doDeleteFiles( params );
      return buildOkResponse();

    } catch ( Throwable t ) {
      return buildServerErrorResponse( t );
    }
  }

  /**
   * Permanently deletes the selected list of files from the repository.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/deletepermanent
   * </p>
   * <p>
   * Important Note: This end-point is not intended for concurrent execution by the
   * same user or session. It facilitates the User Console deletion UI, and should
   * not be used in a manner inconsistent with how that UI operates.
   *
   * @param params Comma separated list of the files to be deleted.
   * @return Server Response indicating the success of the operation.
   */
  @PUT
  @Path( "/deletepermanent" )
  @Consumes( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully deleted the comma seperated list of fileIds from the system." ),
      @ResponseCode( code = 403, condition = "Failure to delete the file due to path not found." )} )
  public Response doDeleteFilesPermanent( String params ) {
    try {
      fileService.doDeleteFilesPermanent( params );
      return buildOkResponse();
    } catch ( Throwable t ) {
      t.printStackTrace();
      return buildServerErrorResponse( t );
    }
  }

  /**
   * Moves a list of files from its current location to another.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/{pathId}/move
   * </p>
   *
   * @param destPathId Colon separated path for the destination path.
   * @param params     Comma separated list of files to be moved.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @PUT
  @Path( "{pathId : .+}/move" )
  @Consumes( {MediaType.WILDCARD} )
  @Facet( name = "Unsupported" )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully moved the file." ),
      @ResponseCode( code = 403, condition = "Failure to move the file due to path not found." ),
      @ResponseCode( code = 500, condition = "Failure to move the file." )} )
  public Response doMove( @PathParam( "pathId" ) String destPathId, String params ) {
    try {
      fileService.doMoveFiles( destPathId, params );
      return buildOkResponse();
    } catch ( FileNotFoundException e ) {
      logger.error( Messages.getInstance().getErrorString( "FileResource.DESTINATION_PATH_UNKNOWN", destPathId ), e );
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      logger.error( Messages.getInstance().getErrorString( "FileResource.FILE_MOVE_ACCESS_DENIED", params ), e );
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( Throwable t ) {
      logger.error( Messages.getInstance().getString( "SystemResource.FILE_MOVE_FAILED" ), t );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * Restores a list of files from the user's trash folder to their previous locations.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/restore - restore files to original location
   * PUT pentaho/api/repo/files/restore?overwriteMode=2 - restore files to user home folder, RENAME mode
   * </p>
   *
   * @param params comma separated list of file ids to be restored.
   * @param mode   needed only when restoring files to user home folder,
   *               representing which type of overwrite mode to use. Can be one of this values:
   *               MODE_OVERWRITE (1) - will just replace existing
   *               RENAME (2) - adds a number to the end of the file name.
   *               MODE_NO_OVERWRITE (3) - will not overwrite if file exist.
   *               null - no overwrite mode
   */
  @PUT
  @Path( "/restore" )
  @Consumes( {MediaType.WILDCARD} )
  @Facet( name = "Unsupported" )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully restored the file." ),
      @ResponseCode( code = 307, condition = "Cannot restore in origin folder, can restore in home folder without "
          + "conflicts" ),
      @ResponseCode( code = 403, condition = "Failure to Restore the file." ),
      @ResponseCode( code = 409, condition = "Cannot restore in origin folder, cannot restore in home folder without "
          + "conflicts" ),
  } )
  public Response doRestore( String params,
                             @QueryParam( value = "overwriteMode" ) Integer mode ) {
    if ( mode != null ) {
      boolean success = fileService.doRestoreFilesInHomeDir( params, mode );
      return success ? buildOkResponse() : buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    } else {
      try {
        fileService.doRestoreFiles( params );
        return buildOkResponse();
      } catch ( UnifiedRepositoryAccessDeniedException e ) {
        // This means, that user doesn't have permissions to write in files origin folder
        // and files can be restored only to userHomeFolder.
        // We are going to find out, if files with such names exist already
        // in userHomeFolder and sent statusCode due to it.
        if ( !fileService.canRestoreToFolderWithNoConflicts( getUserHomeFolder(), params ) ) {
          return buildStatusResponse( Response.Status.CONFLICT );
        } else {
          return buildStatusResponse( Response.Status.NOT_ACCEPTABLE );
        }
      } catch ( InternalError e ) {
        logger.error( Messages.getInstance().getString( "FileResource.FILE_GET_LOCALES" ), e );
        return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
      }
    }
  }

  /**
   * Creates a new file with the provided contents at a given path.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    This PUT body does not contain data.
   *  </pre>
   * </p>
   *
   * @param pathId       The path from the root folder to the root node of the tree to return using colon characters in place of /
   *                     or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @param fileContents An Input Stream with the contents of the file to be created.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}" )
  @Consumes( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully created the file." ),
      @ResponseCode( code = 403, condition = "Failure to create the file due to permissions, file already exists, or invalid path id." )} )
  public Response createFile( @PathParam( "pathId" ) String pathId, InputStream fileContents ) {
    try {
      checkCorrectExtension( pathId );

      fileService.createFile( httpServletRequest.getCharacterEncoding(), pathId, fileContents );
      return buildOkResponse();
    } catch ( FileService.InvalidNameException e ) {
      return Response.status( Response.Status.FORBIDDEN ).entity( "containsIllegalCharacters" ).build();
    } catch ( Throwable t ) {
      return buildServerErrorResponse( t );
    }
  }

  /**
   * Copy selected list of files to a new specified location.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/{pathId}/children?mode=2
   * </p>
   *
   * @param pathId Colon separated path for the destination for files to be copied.
   * @param mode   Default is RENAME (2) which adds a number to the end of the file name. MODE_OVERWRITE (1) will just replace existing
   *               or MODE_NO_OVERWRITE (3) will not copy if file exist.
   * @param params Comma separated list of file ids to be copied.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @PUT
  @Path( "{pathId : .+}/children" )
  @Consumes( {MediaType.TEXT_PLAIN} )
  @Facet( name = "Unsupported" )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully copied the file." ),
      @ResponseCode( code = 500, condition = "Failure to Copy file due to exception while getting file with id fileid..." ),} )
  public Response doCopyFiles( @PathParam( "pathId" ) String pathId, @QueryParam( "mode" ) Integer mode,
                               String params ) {
    try {
      fileService.doCopyFiles( pathId, mode, params );
    } catch ( IllegalArgumentException e ) {
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      logger.error( Messages.getInstance().getErrorString( "FileResource.FILE_COPY_ACCESS_DENIED", params ), e );
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( Exception e ) {
      logger.error( Messages.getInstance().getString( "SystemResource.GENERAL_ERROR" ), e );
      return buildSafeHtmlServerErrorResponse( e );
    }

    return buildOkResponse();
  }

  /**
   * Takes a pathId and returns a Response with the output stream based on the file located at the pathId.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @GET
  @Path( "{pathId : .+}" )
  @Produces( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully get the file or directory." ),
      @ResponseCode( code = 404, condition = "Failed to find the file or resource." ),
      @ResponseCode( code = 500, condition = "Failed to open content." )} )
  public Response doGetFileOrDir( @PathParam( "pathId" ) String pathId ) {
    try {
      FileService.RepositoryFileToStreamWrapper wrapper = fileService.doGetFileOrDir( pathId );
      return buildOkResponse( wrapper );
    } catch ( FileNotFoundException fileNotFound ) {
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( IllegalArgumentException illegalArgument ) {
      return buildStatusResponse( Response.Status.FORBIDDEN );
    }
  }
  /**
   * Checks if a file exists at the specified path in the repository.
   *
   * <p><b>Example Request:</b><br />
   *    GET pentaho/api/repo/exists?pathId=%2Fhome%2Fuser%2Ftest_file.wtr
   * </p>
   *
   * @param pathId Encoded path of the repository file to check. Must be URL-encoded.
   *
   * @return A jax-rs Response object with the appropriate status code
   */

  @GET
  @Path( "/exists" )
  @StatusCodes( {
          @ResponseCode( code = 200, condition = "Successfully finds the file." ),
          @ResponseCode( code = 404, condition = "Invalid Input." ),
          @ResponseCode( code = 404, condition = "Failed to find the file." ),
          @ResponseCode( code = 500, condition = "For any other exceptions." )
  } )
  public Response doesFileExists( @QueryParam ( "pathId" ) String pathId ) {
    try {
      boolean fileExists = fileService.doesExist( URLDecoder.decode( pathId, "UTF-8" ) );
      if ( !fileExists ) {
        return buildStatusResponse( Response.Status.NOT_FOUND );
      }
    } catch ( UnsupportedEncodingException e ) {
      return buildStatusResponse( Response.Status.BAD_REQUEST );
    } catch ( Exception e ) {
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
    return buildOkResponse();
  }

  // Overloaded this method to try and minimize calls to the repo
  // Had to unmap this method since browsers ask for resources with Accepts="*/*" which will default to this method
  // @GET
  // @Path("{pathId : .+}")
  // @Produces({ APPLICATION_ZIP })
  public Response doGetDirAsZip( @PathParam( "pathId" ) String pathId ) {
    String path = fileService.idToPath( pathId );

    if ( !isPathValid( path ) ) {
      return buildStatusResponse( Response.Status.FORBIDDEN );
    }

    // you have to have PublishAction in order to get dir as zip
    if ( !getPolicy().isAllowed( PublishAction.NAME ) ) {
      return buildStatusResponse( Response.Status.FORBIDDEN );
    }

    RepositoryFile repoFile = getRepository().getFile( path );

    if ( repoFile == null ) {
      // file does not exist or is not readable but we can't tell at this point
      return buildStatusResponse( Response.Status.NOT_FOUND );
    }

    return doGetDirAsZip( repoFile );
  }

  /**
   * @param repositoryFile
   * @return
   */
  public Response doGetDirAsZip( RepositoryFile repositoryFile ) {

    String path = repositoryFile.getPath();

    final InputStream is;

    try {
      Exporter exporter = getExporter();
      exporter.setRepoPath( path );
      exporter.setRepoWs( repoWs );

      File zipFile = exporter.doExportAsZip( repositoryFile );
      is = getFileInputStream( zipFile );
    } catch ( Exception e ) {
      return buildServerErrorResponse( e.toString() );
    }

    StreamingOutput streamingOutput = getStreamingOutput( is );

    return buildOkResponse( streamingOutput, APPLICATION_ZIP );
  }

  /**
   * Determines whether a selected file supports parameters or not
   *
   * @param pathId Colon separated path for the repository file.
   * @return (" true " or " false ")
   * @throws FileNotFoundException
   */
  @GET
  @Path( "{pathId : .+}/parameterizable" )
  @Produces( MediaType.TEXT_PLAIN )
  @Facet( name = "Unsupported" )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully get the file or directory." ),
      @ResponseCode( code = 404, condition = "Failed to find the file or resource." )} )
  // have to accept anything for browsers to work
  public String doIsParameterizable( @PathParam( "pathId" ) String pathId ) throws FileNotFoundException {
    boolean hasParameterUi = false;
    RepositoryFile repositoryFile = getRepository().getFile( fileService.idToPath( pathId ) );
    if ( repositoryFile != null ) {
      try {
        hasParameterUi = hasParameterUi( repositoryFile );
      } catch ( NoSuchBeanDefinitionException e ) {
        // Do nothing.
      }
    }
    boolean hasParameters = false;
    if ( hasParameterUi ) {
      try {
        IContentGenerator parameterContentGenerator = getContentGenerator( repositoryFile );
        if ( parameterContentGenerator != null ) {
          ByteArrayOutputStream outputStream = getByteArrayOutputStream();
          parameterContentGenerator.setOutputHandler( new SimpleOutputHandler( outputStream, false ) );
          parameterContentGenerator.setMessagesList( new ArrayList<String>() );

          Map<String, IParameterProvider> parameterProviders = new HashMap<String, IParameterProvider>();

          SimpleParameterProvider parameterProvider = getSimpleParameterProvider();
          parameterProvider.setParameter( "path", encode( repositoryFile.getPath() ) );
          parameterProvider.setParameter( "renderMode", "PARAMETER" );
          parameterProviders.put( IParameterProvider.SCOPE_REQUEST, parameterProvider );

          parameterContentGenerator.setParameterProviders( parameterProviders );
          parameterContentGenerator.setSession( getSession() );
          parameterContentGenerator.createContent();

          if ( outputStream.size() > 0 ) {
            Document document = parseText( outputStream.toString() );

            // exclude all parameters that are of type "system", xactions set system params that have to be ignored.
            @SuppressWarnings( "rawtypes" )
            List nodes = document.selectNodes( "parameters/parameter" );
            for ( int i = 0; i < nodes.size() && !hasParameters; i++ ) {
              Element elem = (Element) nodes.get( i );
              if ( elem.attributeValue( "name" ).equalsIgnoreCase( "output-target" )
                  && elem.attributeValue( "is-mandatory" ).equalsIgnoreCase( "true" ) ) {
                hasParameters = true;
                continue;
              }
              Element attrib =
                  (Element) elem.selectSingleNode( "attribute[@namespace='http://reporting.pentaho"
                      + ".org/namespaces/engine/parameter-attributes/core' and @name='role']" );
              if ( attrib == null || !"system".equals( attrib.attributeValue( "value" ) ) ) {
                hasParameters = true;
              }
            }
          }
        }
      } catch ( Exception e ) {
        logger.error( getMessagesInstance().getString( "FileResource.PARAM_FAILURE", e.getMessage() ), e );
      }
    }
    return Boolean.toString( hasParameters );
  }

  /**
   * Download the selected file or folder from the repository. In order to download file from the repository, the user needs to
   * have Publish action.  How the file comes down to the user and where it is saved is system and browser dependent.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/download?locale=de
   * </p>
   *
   * @param pathId          Colon separated path for the repository file.
   * @param strWithManifest true or false (download file with manifest).  Defaults to true  (include manifest) if this string can't be directly
   *                        parsed to 'false' (case sensitive).  This argument is only used if a directory is being downloaded.
   * @param userAgent       A string representing the type of browser to use.  Currently only applicable if contains 'FireFox' as FireFox
   *                        requires a header with encoding information (UTF-8) and a quoted filename, otherwise encoding information is not
   *                        supplied and the filename is not quoted.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      Encrypted file stream
   *    </pre>
   */
  @GET
  @Path( "{pathId : .+}/download" )
  @Produces( MediaType.WILDCARD )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successful download." ),
      @ResponseCode( code = 400, condition = "Usually a bad pathId." ),
      @ResponseCode( code = 403, condition = "pathId points at a file the user doesn't have access to." ),
      @ResponseCode( code = 404, condition = "File not found." ),
      @ResponseCode( code = 500, condition = "Failed to download file for another reason." )} )
  // have to accept anything for browsers to work
  public Response doGetFileOrDirAsDownload( @HeaderParam( "user-agent" ) String userAgent,
                                            @PathParam( "pathId" ) String pathId, @QueryParam( "withManifest" ) String strWithManifest ) {
    FileService.DownloadFileWrapper wrapper;
    try {
      wrapper = fileService.doGetFileOrDirAsDownload( userAgent, pathId, strWithManifest );
      return buildZipOkResponse( wrapper );
    } catch ( InvalidParameterException e ) {
      logger.error( getMessagesInstance().getString( "FileResource.EXPORT_FAILED", e.getMessage() ), e );
      return buildStatusResponse( Response.Status.BAD_REQUEST );
    } catch ( IllegalSelectorException e ) {
      logger.error( getMessagesInstance().getString( "FileResource.EXPORT_FAILED", e.getMessage() ), e );
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( PentahoAccessControlException e ) {
      logger.error( getMessagesInstance().getString( "FileResource.EXPORT_FAILED", e.getMessage() ), e );
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getString( "FileResource.EXPORT_FAILED", e.getMessage() ), e );
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( Throwable e ) {
      logger.error( getMessagesInstance().getString( "FileResource.EXPORT_FAILED", pathId + " " + e.getMessage() ), e );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * Retrieves the file from the repository as inline. This is mainly used for css and dependent files for the html
   * document.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/inline
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot; standalone=&quot;yes&quot;?&gt;&lt;repositoryFileAclDto&gt;&lt;entriesInheriting&gt;true&lt;/entriesInheriting&gt;&lt;id&gt;d45d4972-989e-48d5-8bd0-f7024a77f08f&lt;/id&gt;&lt;owner&gt;admin&lt;/owner&gt;&lt;ownerType&gt;0&lt;/ownerType&gt;&lt;/repositoryFileAclDto&gt;
   *    </pre>
   */
  @GET
  @Path( "{pathId : .+}/inline" )
  @Produces( MediaType.WILDCARD )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved file." ),
      @ResponseCode( code = 403, condition = "Failed to retrieve file due to permission problem." ),
      @ResponseCode( code = 404, condition = "Failed to retrieve file due because file was not found." ),
      @ResponseCode( code = 500, condition = "Failed to download file because of some other error." )} )
  public Response doGetFileAsInline( @PathParam( "pathId" ) String pathId ) {
    try {
      FileService.RepositoryFileToStreamWrapper wrapper = fileService.doGetFileAsInline( pathId );
      return buildOkResponse( wrapper );
    } catch ( IllegalArgumentException e ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), e );
      return buildStatusResponse( Response.Status.FORBIDDEN );
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), e );
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( InternalError e ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), e );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * This method is used to update and save the acls of the selected file to the repository.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/acl
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot; standalone=&quot;yes&quot;?&gt;&lt;repositoryFileAclDto&gt;&lt;entriesInheriting&gt;true&lt;/entriesInheriting&gt;&lt;id&gt;d45d4972-989e-48d5-8bd0-f7024a77f08f&lt;/id&gt;&lt;owner&gt;admin&lt;/owner&gt;&lt;ownerType&gt;0&lt;/ownerType&gt;&lt;/repositoryFileAclDto&gt;
   *  </pre>
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @param aclXml Acl of the repository file RepositoryFileAclDto.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/acl" )
  @Consumes( {MediaType.APPLICATION_XML} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully saved file." ),
      @ResponseCode( code = 403, condition = "Failed to save acls due to missing or incorrect properties." ),
      @ResponseCode( code = 400, condition = "Failed to save acls due to malformed xml." ),
      @ResponseCode( code = 500, condition = "Failed to save acls due to another error." )} )
  public Response setFileAcls( @PathParam( "pathId" ) String pathId, StreamSource aclXml ) {
    /*
     * [BISERVER-14294] Ensuring the owner is set to a non-null, non-empty string value to prevent any issues
     * that might cause problems with the repository. Then following it up with a user existence check
     *
     * [BISERVER-14409] What we need to check is that the users or roles don't contain invalid characters.
     *
     * We can't check if a user or a role exist, some scenarios like mixed AuthZ / AuthN are unable of confirming
     * that a user or role exist. One of such scenarios is with SAML.
     */

    try {
      Unmarshaller unmarshaller = getUnmarshaller( RepositoryFileAclDto.class );
      XMLStreamReader xsr = getSecureXmlStreamReader( aclXml );
      RepositoryFileAclDto acl = (RepositoryFileAclDto) unmarshaller.unmarshal( xsr );
      if ( validateUsersAndRoles( acl ) ) {
        fileService.setFileAcls( pathId, acl );
        return buildOkResponse();
      } else {
        logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ) );
        return buildStatusResponse( Response.Status.FORBIDDEN );
      }
    } catch ( Exception exception ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), exception );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * This method is used to update and save the acls of the selected file to the repository.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/acl
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot; standalone=&quot;yes&quot;?&gt;&lt;repositoryFileAclDto&gt;&lt;entriesInheriting&gt;true&lt;/entriesInheriting&gt;&lt;id&gt;d45d4972-989e-48d5-8bd0-f7024a77f08f&lt;/id&gt;&lt;owner&gt;admin&lt;/owner&gt;&lt;ownerType&gt;0&lt;/ownerType&gt;&lt;/repositoryFileAclDto&gt;
   *  </pre>
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @param acl    Acl of the repository file RepositoryFileAclDto.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/acl" )
  @Consumes( {MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully saved file." ),
      @ResponseCode( code = 403, condition = "Failed to save acls due to missing or incorrect properties." ),
      @ResponseCode( code = 400, condition = "Failed to save acls due to malformed xml." ),
      @ResponseCode( code = 500, condition = "Failed to save acls due to another error." )} )
  public Response setFileAcls( @PathParam( "pathId" ) String pathId, RepositoryFileAclDto acl ) {
    /*
     * [BISERVER-14294] Ensuring the owner is set to a non-null, non-empty string value to prevent any issues
     * that might cause problems with the repository. Then following it up with a user existence check
     *
     * [BISERVER-14409] What we need to check is that the users or roles don't contain invalid characters.
     *
     * We can't check if a user or a role exist, some scenarios like mixed AuthZ / AuthN are unable of confirming
     * that a user or role exist. One of such scenarios is with SAML.
     */
    try {
      if ( validateUsersAndRoles( acl ) ) {
        fileService.setFileAcls( pathId, acl );
        return buildOkResponse();
      } else {
        logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ) );
        return buildStatusResponse( Response.Status.FORBIDDEN );
      }
    } catch ( Exception exception ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), exception );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  protected XMLStreamReader getSecureXmlStreamReader( StreamSource xmlSource ) throws XMLStreamException {
    XMLInputFactory xif = XMLInputFactory.newFactory();
    xif.setProperty( XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false );
    xif.setProperty( XMLInputFactory.SUPPORT_DTD, false );
    XMLStreamReader xsr = xif.createXMLStreamReader( xmlSource );
    return xsr;
  }

  protected Unmarshaller getUnmarshaller( Class<?> clazz ) throws JAXBException {
    ContextResolver<JAXBContext> jaxbResolver = null;
    JAXBContext jaxbContext = null;
    if ( null != providers ) { // should never be null except in unit tests
      jaxbResolver = providers.getContextResolver( JAXBContext.class, MediaType.APPLICATION_XML_TYPE );
    }
    if ( null != jaxbResolver ) {
      jaxbContext = jaxbResolver.getContext( clazz );
    }
    if ( null == jaxbContext ) {
      jaxbContext = JAXBContext.newInstance( clazz );
    }
    Unmarshaller unmarshaller = jaxbContext.createUnmarshaller();
    return unmarshaller;
  }

  /**
   * Store content creator for the given path of created content.
   *
   * @param pathId            colon separated path for the repository file that was created by the contenCreator below
   *                          <pre function="syntax.xml">
   *                                                :path:to:file:id
   *                                                </pre>
   * @param contentCreatorXml Repository file that created the file at the above pathId location
   *                          <pre function="syntax.xml">
   *                                                &lt;repositoryFileDto&gt;
   *                                                &lt;createdDate&gt;1402911997019&lt;/createdDate&gt;
   *                                                &lt;fileSize&gt;3461&lt;/fileSize&gt;
   *                                                &lt;folder&gt;false&lt;/folder&gt;
   *                                                &lt;hidden&gt;false&lt;/hidden&gt;
   *                                                &lt;id&gt;ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/id&gt;
   *                                                &lt;lastModifiedDate&gt;1406647160536&lt;/lastModifiedDate&gt;
   *                                                &lt;locale&gt;en&lt;/locale&gt;
   *                                                &lt;localePropertiesMapEntries&gt;
   *                                                &lt;localeMapDto&gt;
   *                                                &lt;locale&gt;default&lt;/locale&gt;
   *                                                &lt;properties&gt;
   *                                                &lt;stringKeyStringValueDto&gt;
   *                                                &lt;key&gt;file.title&lt;/key&gt;
   *                                                &lt;value&gt;myFile&lt;/value&gt;
   *                                                &lt;/stringKeyStringValueDto&gt;
   *                                                &lt;stringKeyStringValueDto&gt;
   *                                                &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *                                                &lt;value&gt;nt:unstructured&lt;/value&gt;
   *                                                &lt;/stringKeyStringValueDto&gt;
   *                                                &lt;stringKeyStringValueDto&gt;
   *                                                &lt;key&gt;title&lt;/key&gt;
   *                                                &lt;value&gt;myFile&lt;/value&gt;
   *                                                &lt;/stringKeyStringValueDto&gt;
   *                                                &lt;stringKeyStringValueDto&gt;
   *                                                &lt;key&gt;file.description&lt;/key&gt;
   *                                                &lt;value&gt;myFile Description&lt;/value&gt;
   *                                                &lt;/stringKeyStringValueDto&gt;
   *                                                &lt;/properties&gt;
   *                                                &lt;/localeMapDto&gt;
   *                                                &lt;/localePropertiesMapEntries&gt;
   *                                                &lt;locked&gt;false&lt;/locked&gt;
   *                                                &lt;name&gt;myFile.prpt&lt;/name&gt;&lt;/name&gt;
   *                                                &lt;originalParentFolderPath&gt;/public/admin&lt;/originalParentFolderPath&gt;
   *                                                &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *                                                &lt;path&gt;/public/admin/ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/path&gt;
   *                                                &lt;title&gt;myFile&lt;/title&gt;
   *                                                &lt;versionId&gt;1.9&lt;/versionId&gt;
   *                                                &lt;versioned&gt;true&lt;/versioned&gt;
   *                                                &lt;/repositoryFileAclDto&gt;
   *                                                </pre>
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @PUT
  @Path( "{pathId : .+}/creator" )
  @Consumes( {MediaType.APPLICATION_XML} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved file." ),
      @ResponseCode( code = 500, condition = "Failed to download file because of some other error." )} )
  @Facet( name = "Unsupported" )
  public Response doSetContentCreator( @PathParam( "pathId" ) String pathId, StreamSource contentCreatorXml ) {
    try {
      Unmarshaller unmarshaller = getUnmarshaller( RepositoryFileDto.class );
      XMLStreamReader xsr = getSecureXmlStreamReader( contentCreatorXml );
      RepositoryFileDto contentCreator = (RepositoryFileDto) unmarshaller.unmarshal( xsr );
      fileService.doSetContentCreator( pathId, contentCreator );
      return buildOkResponse();
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getErrorString( "FileResource.FILE_NOT_FOUND", pathId ), e );
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( Throwable t ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), t );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * Store content creator for the given path of created content.
   *
   * @param pathId         colon separated path for the repository file that was created by the contenCreator below
   *                       <pre function="syntax.xml">
   *                                             :path:to:file:id
   *                                             </pre>
   * @param contentCreator Repository file that created the file at the above pathId location
   *                       <pre function="syntax.xml">
   *                                             &lt;repositoryFileDto&gt;
   *                                             &lt;createdDate&gt;1402911997019&lt;/createdDate&gt;
   *                                             &lt;fileSize&gt;3461&lt;/fileSize&gt;
   *                                             &lt;folder&gt;false&lt;/folder&gt;
   *                                             &lt;hidden&gt;false&lt;/hidden&gt;
   *                                             &lt;id&gt;ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/id&gt;
   *                                             &lt;lastModifiedDate&gt;1406647160536&lt;/lastModifiedDate&gt;
   *                                             &lt;locale&gt;en&lt;/locale&gt;
   *                                             &lt;localePropertiesMapEntries&gt;
   *                                             &lt;localeMapDto&gt;
   *                                             &lt;locale&gt;default&lt;/locale&gt;
   *                                             &lt;properties&gt;
   *                                             &lt;stringKeyStringValueDto&gt;
   *                                             &lt;key&gt;file.title&lt;/key&gt;
   *                                             &lt;value&gt;myFile&lt;/value&gt;
   *                                             &lt;/stringKeyStringValueDto&gt;
   *                                             &lt;stringKeyStringValueDto&gt;
   *                                             &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *                                             &lt;value&gt;nt:unstructured&lt;/value&gt;
   *                                             &lt;/stringKeyStringValueDto&gt;
   *                                             &lt;stringKeyStringValueDto&gt;
   *                                             &lt;key&gt;title&lt;/key&gt;
   *                                             &lt;value&gt;myFile&lt;/value&gt;
   *                                             &lt;/stringKeyStringValueDto&gt;
   *                                             &lt;stringKeyStringValueDto&gt;
   *                                             &lt;key&gt;file.description&lt;/key&gt;
   *                                             &lt;value&gt;myFile Description&lt;/value&gt;
   *                                             &lt;/stringKeyStringValueDto&gt;
   *                                             &lt;/properties&gt;
   *                                             &lt;/localeMapDto&gt;
   *                                             &lt;/localePropertiesMapEntries&gt;
   *                                             &lt;locked&gt;false&lt;/locked&gt;
   *                                             &lt;name&gt;myFile.prpt&lt;/name&gt;&lt;/name&gt;
   *                                             &lt;originalParentFolderPath&gt;/public/admin&lt;/originalParentFolderPath&gt;
   *                                             &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *                                             &lt;path&gt;/public/admin/ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/path&gt;
   *                                             &lt;title&gt;myFile&lt;/title&gt;
   *                                             &lt;versionId&gt;1.9&lt;/versionId&gt;
   *                                             &lt;versioned&gt;true&lt;/versioned&gt;
   *                                             &lt;/repositoryFileAclDto&gt;
   *                                             </pre>
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   */
  @PUT
  @Path( "{pathId : .+}/creator" )
  @Consumes( {MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved file." ),
      @ResponseCode( code = 500, condition = "Failed to download file because of some other error." )} )
  @Facet( name = "Unsupported" )
  public Response doSetContentCreator( @PathParam( "pathId" ) String pathId, RepositoryFileDto contentCreator ) {
    try {
      fileService.doSetContentCreator( pathId, contentCreator );
      return buildOkResponse();
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getErrorString( "FileResource.FILE_NOT_FOUND", pathId ), e );
      return buildStatusResponse( Response.Status.NOT_FOUND );
    } catch ( Throwable t ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), t );
      return buildStatusResponse( Response.Status.INTERNAL_SERVER_ERROR );
    }
  }

  /**
   * Retrieves the list of locale maps for the selected repository file.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/locales
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @return List<LocaleMapDto> the list of locales.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    &lt;localePropertiesMapEntries&gt;
   *    &lt;localeMapDto&gt;
   *    &lt;locale&gt;default&lt;/locale&gt;
   *    &lt;properties&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;file.title&lt;/key&gt;
   *    &lt;value&gt;myFile&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *    &lt;value&gt;nt:unstructured&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;title&lt;/key&gt;
   *    &lt;value&gt;myFile&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;file.description&lt;/key&gt;
   *    &lt;value&gt;myFile Description&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;/properties&gt;
   *    &lt;/localeMapDto&gt;
   *    &lt;/localePropertiesMapEntries&gt;
   *  </pre>
   */
  @GET
  @Path( "{pathId : .+}/locales" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved locale information." ),
      @ResponseCode( code = 404, condition = "Failed to retrieve locales because the file was not found." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve locales due to some other error." )} )
  public LocaleMapDtoWrapper doGetFileLocales( @PathParam( "pathId" ) String pathId ) {
    List<LocaleMapDto> locales = new ArrayList<LocaleMapDto>();
    try {
      locales = fileService.doGetFileLocales( pathId );
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getErrorString( "FileResource.FILE_NOT_FOUND", pathId ), e );
    } catch ( Throwable t ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), t );
    }
    return new LocaleMapDtoWrapper( locales );
  }

  /**
   * Retrieve the list of locale properties for a given locale.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/localeProperties?locale=ja
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @param locale The specified locale.
   * @return A list of locale properties.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    &lt;stringKeyStringValueDtoes&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;file.title&lt;/key&gt;
   *    &lt;value&gt;File Title&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *    &lt;value&gt;nt:unstructured&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;stringKeyStringValueDto&gt;
   *    &lt;key&gt;title&lt;/key&gt;
   *    &lt;value&gt;File Title&lt;/value&gt;
   *    &lt;/stringKeyStringValueDto&gt;
   *    &lt;/stringKeyStringValueDtoes&gt;
   *  </pre>
   */
  @GET
  @Path( "{pathId : .+}/localeProperties" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved locale properties." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve locale properties due to some other error." )} )
  public StringKeyStringValueDtoWrapper doGetLocaleProperties( @PathParam( "pathId" ) String pathId,
                                                              @QueryParam( "locale" ) String locale ) {
    return new StringKeyStringValueDtoWrapper( fileService.doGetLocaleProperties( pathId, locale ) );
  }

  /**
   * Save list of locale properties for a given locale.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/localeProperties?locale=ja
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot; standalone=&quot;yes&quot;?&gt;&lt;stringKeyStringValueDtoes&gt;&lt;stringKeyStringValueDto&gt;&lt;key&gt;file.title&lt;/key&gt;&lt;value&gt;&#227;&#131;&#129;&#227;&#131;&#163;&#227;&#131;&#188;&#227;&#131;&#136;&#233;&#129;&#184;&#230;&#138;&#158;&#227;&#131;&#170;&#227;&#130;&#185;&#227;&#131;&#136;&lt;/value&gt;&lt;/stringKeyStringValueDto&gt;&lt;stringKeyStringValueDto&gt;&lt;key&gt;jcr:primaryType&lt;/key&gt;&lt;value&gt;nt:unstructured&lt;/value&gt;&lt;/stringKeyStringValueDto&gt;&lt;stringKeyStringValueDto&gt;&lt;key&gt;file.description&lt;/key&gt;&lt;value&gt;&#232;&#164;&#135;&#230;&#149;&#176;&#227;&#129;&#174;&#227;&#131;&#129;&#227;&#131;&#163;&#227;&#131;&#188;&#227;&#131;&#136;&#227;&#130;&#191;&#227;&#130;&#164;&#227;&#131;&#151;&#227;&#130;&#146;&#232;&#161;&#168;&#231;&#164;&#186;&#227;&#129;&#151;&#227;&#129;&#190;&#227;&#129;&#153;&lt;/value&gt;&lt;/stringKeyStringValueDto&gt;&lt;/stringKeyStringValueDtoes&gt;
   *  </pre>
   * </p>
   *
   * @param pathId     Colon separated path for the repository file.
   * @param locale     A string representation of the locale to set properties on.
   * @param properties The list of locale properties.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/localeProperties" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully updated locale properties." ),
      @ResponseCode( code = 500, condition = "Unable to update locale properties due to some other error." )} )
  public Response doSetLocaleProperties( @PathParam( "pathId" ) String pathId, @QueryParam( "locale" ) String locale,
                                         List<StringKeyStringValueDto> properties ) {
    try {
      fileService.doSetLocaleProperties( pathId, locale, properties );
      return Response.ok().build();
    } catch ( Throwable t ) {
      return Response.serverError().entity( t.getMessage() ).build();
    }
  }

  /**
   * Delete the locale for the selected file.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/deleteLocale?locale=ja
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    This PUT body does not contain data.
   *  </pre>
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @param locale A string representations of the locale to be deleted.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/deleteLocale" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully deleted the locale." ),
      @ResponseCode( code = 500, condition = "Unable to delete the locale properties due to some other error." )} )
  public Response doDeleteLocale( @PathParam( "pathId" ) String pathId, @QueryParam( "locale" ) String locale ) {
    try {
      fileService.doDeleteLocale( pathId, locale );
      return buildOkResponse();
    } catch ( Throwable t ) {
      return buildServerErrorResponse( t );
    }
  }

  /**
   * Retrieves the properties of the root directory.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/properties
   * </p>
   *
   * @return file properties object RepositoryFileDto for the root directory.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    &lt;repositoryFileDto&gt;
   *    &lt;createdDate&gt;1406731649407&lt;/createdDate&gt;
   *    &lt;fileSize&gt;-1&lt;/fileSize&gt;
   *    &lt;folder&gt;true&lt;/folder&gt;
   *    &lt;hidden&gt;false&lt;/hidden&gt;
   *    &lt;id&gt;6d93372c-4908-47af-9815-3aa6307e392c&lt;/id&gt;
   *    &lt;locale&gt;en&lt;/locale&gt;
   *    &lt;locked&gt;false&lt;/locked&gt;
   *    &lt;name/&gt;
   *    &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *    &lt;path&gt;/&lt;/path&gt;
   *    &lt;title/&gt;
   *    &lt;versioned&gt;false&lt;/versioned&gt;
   *    &lt;/repositoryFileDto&gt;
   *  </pre>
   */
  @GET
  @Path( "/properties" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the properties of the root directory." ),
      @ResponseCode( code = 404, condition = "Unable to retrieve the properties of the root directory due to file not found error." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve the properties of the root directory due to some other error." )} )
  public RepositoryFileDto doGetRootProperties() {
    return fileService.doGetRootProperties();
  }

  /**
   * Checks whether the current user has permissions to the selected files.  This can check for more than one permission at once
   * but will only return true if all permissions checked are valid.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.txt/canAccessMap?permissions=1
   * </p>
   *
   * @param pathId      Colon separated path for the repository file.
   * @param permissions Pipe separated permissions to be checked.
   * @return List of permissions for the selected files.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    {"setting":[{"name":"1","value":"true"}]}
   *  </pre>
   */
  @GET
  @Path( "{pathId : .+}/canAccessMap" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the permissions of the file." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve the permissions of the file due to some other error." )} )
  public SettingsWrapper doGetCanAccessList( @PathParam( "pathId" ) String pathId,
                                           @QueryParam( "permissions" ) String permissions ) {
    return new SettingsWrapper( fileService.doGetCanAccessList( pathId, permissions ) );
  }

  /**
   * Checks whether the current user has permissions to the provided list of paths.
   *
   * <p><b>Example Request:</b><br />
   * POST pentaho/api/repo/files/pathsAccessList
   * <br /><b>POST data:</b>
   * <pre function="syntax.xml">
   *    &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot;?&gt;
   *    &lt;stringListWrapper&gt;
   *    &lt;strings&gt;/public&lt;/strings&gt;
   *    &lt;/stringListWrapper&gt;
   *  </pre>
   * </p>
   *
   * @param pathsWrapper Collection of Strings containing the paths to be checked.
   * @return A collection of the permission settings for the paths.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    &lt;settings&gt;
   *    &lt;setting&gt;
   *    &lt;name&gt;
   *    /public
   *    &lt;/name&gt;
   *    &lt;value&gt;
   *    0
   *    &lt;/value&gt;
   *    &lt;/setting&gt;
   *    &lt;setting&gt;
   *    &lt;name&gt;
   *    /public
   *    &lt;/name&gt;
   *    &lt;value&gt;
   *    1
   *    &lt;/value&gt;
   *    &lt;/setting&gt;
   *    &lt;/settings&gt;
   *  </pre>
   */
  @POST
  @Path( "/pathsAccessList" )
  @Consumes( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the permissions of the given paths." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve the permissions of the given paths due to some other error." ) } )
  public SettingsWrapper doGetPathsAccessList( StringListWrapper pathsWrapper ) {
    return new SettingsWrapper( fileService.doGetPathsAccessList( pathsWrapper ) );
  }

  /**
   * Check whether the current user has specific permission on the selected repository file.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/canAccess?permissions=1
   * </p>
   *
   * @param pathId      Colon separated path for the repository file.
   * @param permissions Pipe separated list of permissions.
   * @return String "true" if the user has requested permissions on the file, or "false" otherwise.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      true
   *    </pre>
   */
  @GET
  @Path( "{pathId : .+}/canAccess" )
  @Produces( MediaType.TEXT_PLAIN )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the permissions of the given paths." ),
      @ResponseCode( code = 500, condition = "Unable to retrieve the permissions of the given paths due to some other error." )} )
  public String doGetCanAccess( @PathParam( "pathId" ) String pathId,
                                @QueryParam( "permissions" ) String permissions ) {
    return fileService.doGetCanAccess( pathId, permissions );
  }

  /**
   * Checks to see if the current user is an administer of the platform and returns a boolean response.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/canAdminister
   * </p>
   *
   * @return String "true" if the user can administer the platform, or "false" otherwise.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      true
   *    </pre>
   */
  @GET
  @Path( "/canAdminister" )
  @Produces( MediaType.TEXT_PLAIN )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns a boolean value, either true or false" )} )
  public String doGetCanAdminister() {
    try {
      return fileService.doCanAdminister() ? "true" : "false";
    } catch ( Exception e ) {
      return "false";
    }
  }

  /**
   * Returns the list of reserved characters from the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/reservedCharacters
   * </p>
   *
   * @return List of characters that are reserved by the repository.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  "/ \"
   * </pre>
   */
  @GET
  @Path( "/reservedCharacters" )
  @Produces( {MediaType.TEXT_PLAIN} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns a list of repositroy reserved characters" )} )
  public Response doGetReservedChars() {
    StringBuffer buffer = fileService.doGetReservedChars();
    return buildPlainTextOkResponse( buffer.toString() );
  }

  /**
   * Returns the list of reserved characters from the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/reservedCharactersDisplay
   * </p>
   *
   * @return List of characters that are reserved by the repository.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  "/, \, \t, \r, \nF"
   * </pre>
   */
  @GET
  @Path( "/reservedCharactersDisplay" )
  @Produces( {MediaType.TEXT_PLAIN} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns a list of repositroy reserved characters" )} )
  public Response doGetReservedCharactersDisplay() {
    StringBuffer buffer = fileService.doGetReservedCharactersDisplay();
    return buildPlainTextOkResponse( buffer.toString() );
  }

  /**
   * Checks the users permission to determine if that user can create new content in the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/canCreate
   * </p>
   *
   * @return String "true" if the user can create new content, or "false" otherwise.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      true
   *    </pre>
   */
  @GET
  @Path( "/canCreate" )
  @Produces( MediaType.TEXT_PLAIN )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns true or false depending on the users permissions" )} )
  public String doGetCanCreate() {
    return fileService.doGetCanCreate();
  }

  /**
   * Checks the users permission to determine if that user can edit an existing content in the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/canEdit
   * </p>
   *
   * @return String "true" if the user can edit existing content, or "false" otherwise.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *      true
   *    </pre>
   */
  @GET
  @Path( "/canEdit" )
  @Produces( MediaType.TEXT_PLAIN )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns true or false depending on the users permissions" )} )
  public String doGetCanEdit() {
    return fileService.doGetCanEdit();
  }


  /**
   * Retrieves the ACL settings of the requested repository file in either xml or json format.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/acl
   * </p>
   *
   * @param pathId colon separated path for the repository file.
   * @return RepositoryFileAclDto object containing the ACL settings of the requested file.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *    &lt;repositoryFileAclDto&gt;
   *    &lt;aces&gt;
   *    &lt;modifiable&gt;true&lt;/modifiable&gt;
   *    &lt;permissions&gt;4&lt;/permissions&gt;
   *    &lt;recipient&gt;admin&lt;/recipient&gt;
   *    &lt;recipientType&gt;0&lt;/recipientType&gt;
   *    &lt;/aces&gt;
   *    &lt;aces&gt;
   *    &lt;modifiable&gt;false&lt;/modifiable&gt;
   *    &lt;permissions&gt;4&lt;/permissions&gt;
   *    &lt;recipient&gt;Administrator&lt;/recipient&gt;
   *    &lt;recipientType&gt;1&lt;/recipientType&gt;
   *    &lt;/aces&gt;
   *    &lt;entriesInheriting&gt;true&lt;/entriesInheriting&gt;
   *    &lt;id&gt;068390ba-f90d-46e3-8c55-bbe55e24b2fe&lt;/id&gt;
   *    &lt;owner&gt;admin&lt;/owner&gt;
   *    &lt;ownerType&gt;0&lt;/ownerType&gt;
   *    &lt;/repositoryFileAclDto&gt;
   *  </pre>
   */
  @GET
  @Path( "{pathId : .+}/acl" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Returns the requested file permissions in xml or json format" ),
      @ResponseCode( code = 500, condition = "File failed to be retrieved. This could be caused by an invalid path, or the file does not exist." )} )
  public RepositoryFileAclDto doGetFileAcl( @PathParam( "pathId" ) String pathId ) {
    return fileService.doGetFileAcl( pathId );
  }

  /**
   * Retrieves the properties of a selected repository file.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:/properties
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @return A RepositoryDto object containing the properties for the given file.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  {
   *    "createdDate":"1406732545857",
   *    "description":"description",
   *    "fileSize":"1234",
   *    "folder":"false",
   *    "hidden":"false",
   *    "id":"fileId",
   *    "lastModifiedDate":"1406732545858",
   *    "locale":"en",
   *    "localePropertiesMapEntries":[
   *      {
   *        "locale":"default",
   *        "properties":[
   *          {"key":"file.title","value":"afile"},
   *          {"key":"description","value":"afile.prpti"},
   *          {"key":"jcr:primaryType","value":"nt:unstructured"},
   *          {"key":"title","value":"afile"},
   *          {"key":"file.description","value":"afile.prpti"}
   *        ]
   *      }
   *    ],
   *    "locked":"false",
   *    "name":"filename",
   *    "ownerType":"-1","path":"pathToFile:filename",
   *    "title":"title","versioned":"false"
   *  }
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/properties" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the properties for a file." ),
      @ResponseCode( code = 204, condition = "Invalid file path." )} )
  public RepositoryFileDto doGetProperties( @PathParam( "pathId" ) String pathId ) {
    try {
      return fileService.doGetProperties( pathId );
    } catch ( FileNotFoundException fileNotFound ) {
      logger.error( getMessagesInstance().getString( "SystemResource.GENERAL_ERROR" ), fileNotFound );
      //TODO: What do we return in this error case?
      return null;
    }
  }

  /**
   * Retrieves the file by creator id
   *
   * @param pathId Colon separated path for the destination for files to be copied.
   * @return file properties object  RepositoryFileDto
   */
  @GET
  @Path( "{pathId : .+}/creator" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @Facet( name = "Unsupported" )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the content creator for a file." ),
      @ResponseCode( code = 403, condition = "Failure to move the file due to path not found." )} )
  public RepositoryFileDto doGetContentCreator( @PathParam( "pathId" ) String pathId ) {
    try {
      return fileService.doGetContentCreator( pathId );
    } catch ( Throwable t ) {
      return null;
    }
  }

  /**
   * Retrieve the list of executed contents for a selected content from the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/generatedContent?locale=de
   * </p>
   *
   * @param pathId Colon separated path for the destination for files to be copied.
   * @return A list of RepositoryDto objects containing the executed contents for a selected content from the repository.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;List&gt;
   *  &lt;repositoryFileDto&gt;
   *  &lt;createdDate&gt;1402911997019&lt;/createdDate&gt;
   *  &lt;fileSize&gt;3461&lt;/fileSize&gt;
   *  &lt;folder&gt;false&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/id&gt;
   *  &lt;lastModifiedDate&gt;1406647160536&lt;/lastModifiedDate&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;localePropertiesMapEntries&gt;
   *  &lt;localeMapDto&gt;
   *  &lt;locale&gt;default&lt;/locale&gt;
   *  &lt;properties&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;file.title&lt;/key&gt;
   *  &lt;value&gt;myFile&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *  &lt;value&gt;nt:unstructured&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;title&lt;/key&gt;
   *  &lt;value&gt;myFile&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;file.description&lt;/key&gt;
   *  &lt;value&gt;myFile Description&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;/properties&gt;
   *  &lt;/localeMapDto&gt;
   *  &lt;/localePropertiesMapEntries&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;myFile.prpt&lt;/name&gt;&lt;/name&gt;
   *  &lt;originalParentFolderPath&gt;/public/admin&lt;/originalParentFolderPath&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/public/admin/ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/path&gt;
   *  &lt;title&gt;myFile&lt;/title&gt;
   *  &lt;versionId&gt;1.9&lt;/versionId&gt;
   *  &lt;versioned&gt;true&lt;/versioned&gt;
   *  &lt;/repositoryFileAclDto&gt;
   *  &lt;/List&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/generatedContent" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of RepositoryFileDto objects." ),
      @ResponseCode( code = 200, condition = "Empty list of RepositoryFileDto objects." )} )
  public RepositoryFileDtoWrapper doGetGeneratedContent( @PathParam ( "pathId" ) String pathId ) {
    List<RepositoryFileDto> repositoryFileDtoList = new ArrayList<RepositoryFileDto>();
    try {
      repositoryFileDtoList = fileService.doGetGeneratedContent( pathId );
    } catch ( FileNotFoundException e ) {
      //return the empty list
    } catch ( Throwable t ) {
      logger.error( getMessagesInstance().getString( "FileResource.GENERATED_CONTENT_FAILED", pathId ), t );
    }
    return new RepositoryFileDtoWrapper( repositoryFileDtoList );
  }

  /**
   * Retrieve the executed contents for a selected repository file and a given user.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/generatedContentForUser?user=admin
   * </p>
   *
   * @param pathId Colon separated path for the destination for files to be copied.
   * @param user   The username for the generated content folder.
   * @return A list of RepositoryDto objects containing the executed contents for a selected file from the repository.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;List&gt;
   *  &lt;repositoryFileDto&gt;
   *  &lt;createdDate&gt;1402911997019&lt;/createdDate&gt;
   *  &lt;fileSize&gt;3461&lt;/fileSize&gt;
   *  &lt;folder&gt;false&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/id&gt;
   *  &lt;lastModifiedDate&gt;1406647160536&lt;/lastModifiedDate&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;localePropertiesMapEntries&gt;
   *  &lt;localeMapDto&gt;
   *  &lt;locale&gt;default&lt;/locale&gt;
   *  &lt;properties&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;file.title&lt;/key&gt;
   *  &lt;value&gt;myFile&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *  &lt;value&gt;nt:unstructured&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;title&lt;/key&gt;
   *  &lt;value&gt;myFile&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;file.description&lt;/key&gt;
   *  &lt;value&gt;myFile Description&lt;/value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;/properties&gt;
   *  &lt;/localeMapDto&gt;
   *  &lt;/localePropertiesMapEntries&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;myFile.prpt&lt;/name&gt;&lt;/name&gt;
   *  &lt;originalParentFolderPath&gt;/public/admin&lt;/originalParentFolderPath&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/public/admin/ff11ac89-7eda-4c03-aab1-e27f9048fd38&lt;/path&gt;
   *  &lt;title&gt;myFile&lt;/title&gt;
   *  &lt;versionId&gt;1.9&lt;/versionId&gt;
   *  &lt;versioned&gt;true&lt;/versioned&gt;
   *  &lt;/repositoryFileAclDto&gt;
   *  &lt;/List&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/generatedContentForUser" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of RepositoryFileDto objects." ),
      @ResponseCode( code = 200, condition = "Empty list of RepositoryFileDto objects." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public RepositoryFileDtoWrapper doGetGeneratedContentForUser( @PathParam( "pathId" ) String pathId,
                                                               @QueryParam( "user" ) String user ) {
    List<RepositoryFileDto> repositoryFileDtoList = new ArrayList<RepositoryFileDto>();
    try {
      repositoryFileDtoList = fileService.doGetGeneratedContent( pathId, user );
    } catch ( FileNotFoundException e ) {
      //return the empty list
    } catch ( Throwable t ) {
      logger
          .error( getMessagesInstance().getString( "FileResource.GENERATED_CONTENT_FOR_USER_FAILED", pathId, user ), t );
    }
    return new RepositoryFileDtoWrapper( repositoryFileDtoList );
  }

  /**
   * Retrieve the recursive list of files from root of the repository based on the filters provided.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/tree?showHidden=false&filter=*|FILES&_=1389042244670
   * </p>
   *
   * @param depth      How many level should the search go.
   * @param filter     Filter to be applied for search. The filter can be broken down into 3 parts; File types, Child
   *                   Node Filter, and Member Filters. Each part is separated with a pipe (|) character.
   *                   <p/>
   *                   File Types are represented by a word phrase. This phrase is recognized as a file type phrase
   *                   and processed accordingly. Valid File Type word phrases include "FILES", "FOLDERS", and
   *                   "FILES_FOLDERS" and denote whether to return files, folders, or both files and folders,
   *                   respectively.
   *                   <p/>
   *                   The Child Node Filter is a list of allowed names of files separated by the pipe (|) character.
   *                   Each file name in the filter may be a full name or a partial name with one or more wildcard
   *                   characters ("*"). The filter does not apply to root node.
   *                   <p/>
   *                   The Child Node Filter also accepts a structured form, which filters files and folders
   *                   independently instead of applying the same expression to both:
   *                   "{@value TreeNodeFilterSpec#FILE_FILTER_TOKEN}&lt;patterns&gt;" and/or
   *                   "{@value TreeNodeFilterSpec#FOLDER_FILTER_TOKEN}&lt;patterns&gt;", where patterns is a comma
   *                   separated list of names with optional wildcards ("*"). Both clauses are combined with
   *                   "{@value TreeNodeFilterSpec#FILTER_TOKEN_SEPARATOR}" because the pipe (|) is the separator of
   *                   the filter parameter itself. A missing clause means "all", so
   *                   "{@value TreeNodeFilterSpec#FILE_FILTER_TOKEN}*.ktr{@value TreeNodeFilterSpec#INSIDE_FILTER_TOKEN_SEPARATOR}*.kjb"
   *                   returns the complete folder structure containing only ktr and kjb files. This form is only
   *                   supported by repository providers backed by JCR; other providers may ignore it if they did not
   *                   implement the filtering logic.
   *                   <p/>
   *                   The Member Filter portion of the filter parameter allows the caller to specify which
   *                   properties of the metadata to return. Member Filters start with "includeMembers=" or
   *                   "excludeMembers=" followed by a list of comma separated field names that are to be included
   *                   in, or, excluded from, the
   *                   list. Valid field names can be found in org.pentaho.platform.repository2.unified
   *                   .webservices#RepositoryFileAdapter.
   *                   Omission of a member filter will return all members. It is invalid to both and includeMembers=
   *                   and an excludeMembers= clause in the same service call.
   * @param showHidden Include or exclude hidden files from the file list.
   * @return A RepositoryFileTreeDto object containing the files at the root of the repository. Will return files but
   * not folders under the "/" folder. The fields returned will include the name, filesize, description, id and title.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;repositoryFileTreeDto&gt;
   *  &lt;children&gt;
   *  &lt;file&gt;
   *  &lt;createdDate&gt;1405356318621&lt;/createdDate&gt;
   *  &lt;fileSize&gt;-1&lt;/fileSize&gt;
   *  &lt;folder&gt;true&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;fileId;/id&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;admin&lt;/name&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/path/to/dir&lt;/path&gt;
   *  &lt;title&gt;admin&lt;/title&gt;
   *  &lt;versioned&gt;false&lt;/versioned&gt;
   *  &lt;/file&gt;
   *  &lt;/children&gt;
   *  &lt;/repositoryFileTreeDto&gt;
   * </pre>
   */
  @GET
  @Path( "/tree" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of files from root of the repository." ),
      @ResponseCode( code = 404, condition = "Invalid parameters." ),
      @ResponseCode( code = 500, condition = "Server Error." )
  } )
  public RepositoryFileTreeDto doGetRootTree( @QueryParam( "depth" ) Integer depth,
                                              @QueryParam( "filter" ) String filter, @QueryParam( "showHidden" ) Boolean showHidden,
                                              @DefaultValue( "false" ) @QueryParam( "includeAcls" ) Boolean includeAcls ) {
    return fileService.doGetTree( FileUtils.PATH_SEPARATOR, depth, filter, showHidden, includeAcls );
  }

  /**
   * Retrieve a list of child files from the root of the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/children?showHidden=false&filter=*|FILES&_=1389042244670
   * </p>
   *
   * @param filter      Filter to be applied for search. The filter can be broken down into 3 parts; File types, Child Node
   *                    Filter, and Member Filters. Each part is separated with a pipe (|) character.
   *                    <p/>
   *                    File Types are represented by a word phrase. This phrase is recognized as a file type phrase and processed
   *                    accordingly. Valid File Type word phrases include "FILES", "FOLDERS", and "FILES_FOLDERS" and denote
   *                    whether to return files, folders, or both files and folders, respectively.
   *                    <p/>
   *                    The Child Node Filter is a list of allowed names of files separated by the pipe (|) character. Each file
   *                    name in the filter may be a full name or a partial name with one or more wildcard characters ("*"). The
   *                    filter does not apply to root node.
   *                    <p/>
   *                    The Member Filter portion of the filter parameter allows the caller to specify which properties of the
   *                    metadata to return. Member Filters start with "includeMembers=" or "excludeMembers=" followed by a list of
   *                    comma separated field names that are to be included in, or, excluded from, the list. Valid field names can
   *                    be found in  org.pentaho.platform.repository2.unified.webservices#RepositoryFileAdapter.
   *                    Omission of a member filter will return all members. It is invalid to both and includeMembers= and an
   *                    excludeMembers= clause in the same service call.
   * @param showHidden  Include or exclude hidden files from the file list.
   * @param includeAcls Include permission information about the file in the output.
   * @return A RepositoryFileTreeDto object containing the files at the root of the repository. Will return files but not folders under the "/" folder. The fields returned will include the name, filesize, description, id and title.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;repositoryFileTreeDto&gt;
   *  &lt;children&gt;
   *  &lt;file&gt;
   *  &lt;createdDate&gt;1405356318621&lt;/createdDate&gt;
   *  &lt;fileSize&gt;-1&lt;/fileSize&gt;
   *  &lt;folder&gt;true&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;fileId;/id&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;admin&lt;/name&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/path/to/dir&lt;/path&gt;
   *  &lt;title&gt;admin&lt;/title&gt;
   *  &lt;versioned&gt;false&lt;/versioned&gt;
   *  &lt;/file&gt;
   *  &lt;/children&gt;
   *  &lt;/repositoryFileTreeDto&gt;
   * </pre>
   */
  @GET
  @Path( "/children" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of child files from root of the repository." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public RepositoryFileDtoWrapper doGetRootChildren( @QueryParam( "filter" ) String filter,
                                                    @QueryParam( "showHidden" ) Boolean showHidden,
                                                    @DefaultValue( "false" ) @QueryParam( "includeAcls" ) Boolean includeAcls ) {
    return new RepositoryFileDtoWrapper( fileService.doGetChildren( FileUtils.PATH_SEPARATOR, filter, showHidden, includeAcls ) );
  }

  /**
   * Retrieve the recursive list of children of the selected repository file.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:public/tree?showHidden=false&filter=*|FILES&_=1389042244670
   * </p>
   *
   * @param pathId      The path from the root folder to the root node of the tree to return using colon characters
   *                    in place of / or \ characters. To clarify /path/to/file, the encoded pathId would be
   *                    :path:to:file.
   * @param depth       How many level should the search go.
   * @param filter      Filter to be applied for search. The filter can be broken down into 3 parts; File types,
   *                    Child Node Filter, and Member Filters. Each part is separated with a pipe (|) character.
   *                    <p/>
   *                    File Types are represented by a word phrase. This phrase is recognized as a file type phrase
   *                    and processed accordingly. Valid File Type word phrases include "FILES", "FOLDERS", and
   *                    "FILES_FOLDERS" and denote whether to return files, folders, or both files and folders,
   *                    respectively.
   *                    <p/>
   *                    The Child Node Filter is a list of allowed names of files separated by the pipe (|) character
   *                    . Each file name in the filter may be a full name or a partial name with one or more wildcard
   *                    characters ("*"). The filter does not apply to root node.
   *                    <p/>
   *                    The Child Node Filter also accepts a structured form, which filters files and folders
   *                    independently instead of applying the same expression to both:
   *                    "{@value TreeNodeFilterSpec#FILE_FILTER_TOKEN}&lt;patterns&gt;" and/or
   *                    "{@value TreeNodeFilterSpec#FOLDER_FILTER_TOKEN}&lt;patterns&gt;", where patterns is a comma
   *                    separated list of names with optional wildcards ("*"). Both clauses are combined with
   *                    "{@value TreeNodeFilterSpec#FILTER_TOKEN_SEPARATOR}" because the pipe (|) is the separator of
   *                    the filter parameter itself. A missing clause means "all", so
   *                    "{@value TreeNodeFilterSpec#FILE_FILTER_TOKEN}*.ktr{@value TreeNodeFilterSpec#INSIDE_FILTER_TOKEN_SEPARATOR}*.kjb"
   *                    returns the complete folder structure containing only ktr and kjb files. This form is only
   *                    supported by repository providers backed by JCR; other providers may ignore it if they did not
   *                    implement the filtering logic.
   *                    <p/>
   *                    The Member Filter portion of the filter parameter allows the caller to specify which
   *                    properties of the metadata to return. Member Filters start with "includeMembers=" or
   *                    "excludeMembers=" followed by a list of comma separated field names that are to be included
   *                    in, or, excluded from, the list. Valid field names can be found in  org.pentaho.platform
   *                    .repository2.unified.webservices#RepositoryFileAdapter.
   *                    Omission of a member filter will return all members. It is invalid to both and
   *                    includeMembers= and an excludeMembers= clause in the same service call.
   * @param showHidden  Include or exclude hidden files from the file list.
   * @param includeAcls Include permission information about the file in the output.
   * @return A RepositoryFileTreeDto object containing the files at the root of the repository. Will return files but
   * not folders under the "/" folder. The fields returned will include the name, filesize, description, id and title.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;repositoryFileTreeDto&gt;
   *  &lt;children&gt;
   *  &lt;file&gt;
   *  &lt;createdDate&gt;1405356318621&lt;/createdDate&gt;
   *  &lt;fileSize&gt;-1&lt;/fileSize&gt;
   *  &lt;folder&gt;true&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;fileId;/id&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;admin&lt;/name&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/path/to/dir&lt;/path&gt;
   *  &lt;title&gt;admin&lt;/title&gt;
   *  &lt;versioned&gt;false&lt;/versioned&gt;
   *  &lt;/file&gt;
   *  &lt;/children&gt;
   *  &lt;/repositoryFileTreeDto&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/tree" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of files from root of the repository." ),
      @ResponseCode( code = 404, condition = "Invalid parameters." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public RepositoryFileTreeDto doGetTree( @PathParam( "pathId" ) String pathId, @QueryParam( "depth" ) Integer depth,
                                          @QueryParam( "filter" ) String filter, @QueryParam( "showHidden" ) Boolean showHidden,
                                          @DefaultValue( "false" ) @QueryParam( "includeAcls" ) Boolean includeAcls,
                                          @DefaultValue( "false" ) @QueryParam( "includeSysDirs" ) Boolean includeSystemFolders ) {
    return fileService.doGetTree( pathId, depth, filter, showHidden, includeAcls, includeSystemFolders );
  }

  /**
   * Retrieve a list of child files from the selected repository path of the repository.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test/children
   * </p>
   *
   * @param pathId      The path from the root folder to the root node of the tree to return using colon characters in place of /
   *                    or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @param filter      Filter to be applied for search. The filter can be broken down into 3 parts; File types, Child Node
   *                    Filter, and Member Filters. Each part is separated with a pipe (|) character.
   *                    <p/>
   *                    File Types are represented by a word phrase. This phrase is recognized as a file type phrase and processed
   *                    accordingly. Valid File Type word phrases include "FILES", "FOLDERS", and "FILES_FOLDERS" and denote
   *                    whether to return files, folders, or both files and folders, respectively.
   *                    <p/>
   *                    The Child Node Filter is a list of allowed names of files separated by the pipe (|) character. Each file
   *                    name in the filter may be a full name or a partial name with one or more wildcard characters ("*"). The
   *                    filter does not apply to root node.
   *                    <p/>
   *                    The Member Filter portion of the filter parameter allows the caller to specify which properties of the
   *                    metadata to return. Member Filters start with "includeMembers=" or "excludeMembers=" followed by a list of
   *                    comma separated field names that are to be included in, or, excluded from, the list. Valid field names can
   *                    be found in  org.pentaho.platform.repository2.unified.webservices#RepositoryFileAdapter.
   *                    Omission of a member filter will return all members. It is invalid to both and includeMembers= and an
   *                    excludeMembers= clause in the same service call.
   * @param showHidden  Include or exclude hidden files from the file list.
   * @param includeAcls Include permission information about the file in the output.
   * @return A RepositoryFileTreeDto object containing the files at the selected repository path of the repository. Will return files but not folders under the "/" folder. The fields returned will include the name, filesize, description, id and title.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;repositoryFileTreeDto&gt;
   *  &lt;children&gt;
   *  &lt;file&gt;
   *  &lt;createdDate&gt;1405356318621&lt;/createdDate&gt;
   *  &lt;fileSize&gt;-1&lt;/fileSize&gt;
   *  &lt;folder&gt;true&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;fileId;/id&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;admin&lt;/name&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/path/to/dir&lt;/path&gt;
   *  &lt;title&gt;admin&lt;/title&gt;
   *  &lt;versioned&gt;false&lt;/versioned&gt;
   *  &lt;/file&gt;
   *  &lt;/children&gt;
   *  &lt;/repositoryFileTreeDto&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/children" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200,
          condition = "Successfully retrieved the list of child files from selected repository path of the repository." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public RepositoryFileDtoWrapper doGetChildren( @PathParam( "pathId" ) String pathId,
                                                @QueryParam( "filter" ) String filter, @QueryParam( "showHidden" ) Boolean showHidden,
                                                @DefaultValue( "false" ) @QueryParam( "includeAcls" ) Boolean includeAcls ) {

    return new RepositoryFileDtoWrapper( fileService.doGetChildren( pathId, filter, showHidden, includeAcls ) );
  }

  /**
   * Retrieve the list of files in the user's trash folder.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/deleted
   * </p>
   *
   * @return A list of RepositoryDto objects containing the files in the trash folder of the repository.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;repositoryFileDtoes&gt;
   *  &lt;repositoryFileDto&gt;
   *  &lt;createdDate&gt;1405356406448&lt;/createdDate&gt;
   *  &lt;deletedDate&gt;1406573914167&lt;/deletedDate&gt;
   *  &lt;fileSize&gt;10477&lt;/fileSize&gt;
   *  &lt;folder&gt;false&lt;/folder&gt;
   *  &lt;hidden&gt;false&lt;/hidden&gt;
   *  &lt;id&gt;fileId&lt;/id&gt;
   *  &lt;lastModifiedDate&gt;1405356406448&lt;/lastModifiedDate&gt;
   *  &lt;locale&gt;en&lt;/locale&gt;
   *  &lt;localePropertiesMapEntries&gt;
   *  &lt;locale&gt;default&lt;/locale&gt;
   *  &lt;properties&gt;
   *  &lt;key&gt;file.title&lt;/key&gt;
   *  &lt;value&gt;File Title&lt;/value&gt;
   *  &lt;/properties&gt;
   *  &lt;properties&gt;
   *  &lt;key&gt;jcr:primaryType&lt;/key&gt;
   *  &lt;value&gt;nt:unstructured&lt;/value&gt;
   *  &lt;/properties&gt;
   *  &lt;properties&gt;
   *  &lt;key&gt;title&lt;/key&gt;
   *  &lt;value&gt;filename&lt;/value&gt;
   *  &lt;/properties&gt;
   *  &lt;properties&gt;
   *  &lt;key&gt;file.description&lt;/key&gt;
   *  &lt;value /&gt;
   *  &lt;/properties&gt;
   *  &lt;/localePropertiesMapEntries&gt;
   *  &lt;locked&gt;false&lt;/locked&gt;
   *  &lt;name&gt;filename.ext&lt;/name&gt;
   *  &lt;originalParentFolderPath&gt;/original/path/to/file&lt;/originalParentFolderPath&gt;
   *  &lt;ownerType&gt;-1&lt;/ownerType&gt;
   *  &lt;path&gt;/path/to/file&lt;/path&gt;
   *  &lt;title&gt;File Title&lt;/title&gt;
   *  &lt;versionId&gt;1.3&lt;/versionId&gt;
   *  &lt;versioned&gt;true&lt;/versioned&gt;
   *  &lt;/repositoryFileDto&gt;
   *  &lt;/repositoryFileDtoes&gt;
   * </pre>
   */
  @GET
  @Path( "/deleted" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved the list of files from trash folder of the repository." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public RepositoryFileDtoWrapper doGetDeletedFiles() {
    return new RepositoryFileDtoWrapper( fileService.doGetDeletedFiles() );
  }

  /**
   * Retrieve the metadata of the selected file. Even though the hidden flag is a property of the file node itself, and not
   * the metadata child, it is considered metadata from PUC and is included in the setMetadata call.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.xml/metadata
   * </p>
   *
   * @param pathId The path from the root folder to the root node of the tree to return using colon characters in place of /
   *               or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *  &lt;stringKeyStringValueDtos&gt;
   *  &lt;stringKeyStringValueDto&gt;
   *  &lt;key&gt;KEY&lt;key&gt;
   *  &lt;value&gt;KEY&lt;value&gt;
   *  &lt;/stringKeyStringValueDto&gt;
   *  &lt;/stringKeyStringValueDtos&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/metadata" )
  @Produces( {MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully retrieved metadata." ),
      @ResponseCode( code = 403, condition = "Invalid path." ),
      @ResponseCode( code = 500, condition = "Server Error." ) } )
  public StringKeyStringValueDtoWrapper doGetMetadata( @PathParam ( "pathId" ) String pathId ) {
    try {
      return new StringKeyStringValueDtoWrapper( fileService.doGetMetadata( pathId ) );
    } catch ( FileNotFoundException e ) {
      logger.error( getMessagesInstance().getErrorString( "FileResource.FILE_UNKNOWN", pathId ), e );
      return null;
    }
  }

  /**
   * Rename the selected file.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/rename?newName=test_file_8
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    This PUT body does not contain data.
   *  </pre>
   * </p>
   *
   * @param pathId  The path from the root folder to the root node of the tree to return using colon characters in place of /
   *                or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @param newName String indicating the new name of the file.
   * @return Response with 200 OK, if the file does not exist to be renamed the response will return 200 OK with the string "File to be renamed does not exist".
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/rename" )
  @Consumes( {MediaType.WILDCARD} )
  @Produces( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully renamed file." ),
      @ResponseCode( code = 403, condition = "Forbidden." ),
      @ResponseCode( code = 404, condition = "File not found." )} )
  public Response doRename( @PathParam( "pathId" ) String pathId, @QueryParam( "newName" ) String newName ) {
    try {
      if ( FileUtils.containsControlCharacters( newName ) ) {
        return Response.status( Response.Status.FORBIDDEN ).entity( "containsIllegalCharacters" ).build();
      }

      JcrRepositoryFileUtils.checkName( newName );

      boolean success = fileService.doRename( pathId, newName );
      if ( success ) {
        return buildOkResponse();
      }

      return Response.status( Response.Status.NOT_FOUND ).entity( "fileNotFound" ).build();

    } catch ( Throwable t ) {
      return buildServerErrorResponse( t.getMessage() );
    }
  }

  /**
   * Store the metadata of the selected file. Even though the hidden flag is a property of the file node itself, and not
   * the metadata child, it is considered metadata from PUC and is included in the setMetadata call.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:jmeter-test:test_file_1.xml/metadata
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    &lt;?xml version=&quot;1.0&quot; encoding=&quot;UTF-8&quot; standalone=&quot;yes&quot;?&gt;&lt;stringKeyStringValueDtoes&gt;&lt;stringKeyStringValueDto&gt;&lt;key&gt;metadata.key.1&lt;/key&gt;&lt;value&gt;metadata.value.1&lt;/value&gt;&lt;/stringKeyStringValueDto&gt;&lt;/stringKeyStringValueDtoes&gt;
   *  </pre>
   * </p>
   *
   * @param pathId   The path from the root folder to the root node of the tree to return using colon characters in place of /
   *                 or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @param metadataXml A list of StringKeyStringValueDto objects.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/metadata" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @Consumes( {MediaType.APPLICATION_XML} )
  @StatusCodes( {
    @ResponseCode( code = 200, condition = "Successfully stored metadata." ),
    @ResponseCode( code = 403, condition = "Invalid path." ),
    @ResponseCode( code = 400, condition = "Invalid payload." ),
    @ResponseCode( code = 415, condition = "Invalid, missing or unparseable XML payload." ),
    @ResponseCode( code = 500, condition = "Server Error." )} )
  public Response doSetMetadata( @PathParam( "pathId" ) String pathId, StreamSource metadataXml ) {
    if ( metadataXml == null ) {
      return Response.status( Response.Status.UNSUPPORTED_MEDIA_TYPE ).entity( "Missing XML payload." ).build();
    }
    XMLStreamReader xsr = null;
    try {
      xsr = getSecureXmlStreamReader( metadataXml );
      if ( xsr == null ) {
        return Response.status( Response.Status.UNSUPPORTED_MEDIA_TYPE ).entity( "Invalid XML payload." ).build();
      }
      StringKeyStringValueDtoWrapper metadata = unmarshalMetadata( xsr );
      if ( metadata == null || metadata.getStringKeyStringValueDtoes() == null ) {
        return Response.status( Response.Status.BAD_REQUEST ).entity( "Invalid payload." ).build();
      }
      fileService.doSetMetadata( pathId, metadata.getStringKeyStringValueDtoes() );
      return buildOkResponse();
    } catch ( GeneralSecurityException e ) {
      return buildStatusResponse( Response.Status.UNAUTHORIZED );
    } catch ( InvalidXmlPayloadException | JAXBException | XMLStreamException e ) {
      return Response.status( Response.Status.UNSUPPORTED_MEDIA_TYPE ).entity( "Invalid or unparseable XML payload." ).build();
    } catch ( Throwable t ) {
      return buildServerErrorResponse( t.getMessage() );
    } finally {
      closeXmlStreamReader( xsr );
    }
  }

  private StringKeyStringValueDtoWrapper unmarshalMetadata( XMLStreamReader xsr ) throws JAXBException, InvalidXmlPayloadException {
    try {
      Unmarshaller unmarshaller = getUnmarshaller( StringKeyStringValueDtoWrapper.class );
      return (StringKeyStringValueDtoWrapper) unmarshaller.unmarshal( xsr );
    } catch ( RuntimeException e ) {
      if ( e.getCause() instanceof XMLStreamException ) {
        throw new InvalidXmlPayloadException( e );
      }
      throw e;
    }
  }

  private void closeXmlStreamReader( XMLStreamReader xsr ) {
    if ( xsr != null ) {
      try {
        xsr.close();
      } catch ( XMLStreamException e ) {
        logger.warn( "Failed to close XMLStreamReader", e );
      }
    }
  }

  private static class InvalidXmlPayloadException extends Exception {
    InvalidXmlPayloadException( Throwable cause ) {
      super( cause );
    }
  }

  @PUT
  @Path( "{pathId : .+}/metadata" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @Consumes( {MediaType.APPLICATION_JSON} )
  @StatusCodes( {
    @ResponseCode( code = 200, condition = "Successfully retrieved metadata." ),
    @ResponseCode( code = 403, condition = "Invalid path." ),
    @ResponseCode( code = 400, condition = "Invalid payload." ),
    @ResponseCode( code = 500, condition = "Server Error." )} )
  public Response doSetMetadata( @PathParam( "pathId" ) String pathId, StringKeyStringValueDtoWrapper  metadata ) {
    try {
      if ( metadata == null || metadata.getStringKeyStringValueDtoes() == null ) {
        return Response.status( Response.Status.BAD_REQUEST ).entity( "Invalid payload." ).build();
      }
      fileService.doSetMetadata( pathId, metadata.getStringKeyStringValueDtoes() );
      return buildOkResponse();
    } catch ( GeneralSecurityException e ) {
      return buildStatusResponse( Response.Status.UNAUTHORIZED );
    } catch ( Throwable t ) {
      return buildServerErrorResponse( t.getMessage() );
    }
  }


  /**
   * Creates a new folder with the specified name.
   *
   * <p><b>Example Request:</b><br />
   * PUT pentaho/api/repo/files/:public:jmeter-test-dir/createDir
   * <br /><b>PUT data:</b>
   * <pre function="syntax.xml">
   *    This PUT body does not contain data.
   *  </pre>
   * </p>
   *
   * @param pathId The path from the root folder to the root node of the tree to return using colon characters in
   *               place of / or \ characters. To clarify /path/to/file, the encoded pathId would be :path:to:file.
   * @return A jax-rs Response object with the appropriate status code, header, and body.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *        This response does not contain data.
   *    </pre>
   */
  @PUT
  @Path( "{pathId : .+}/createDir" )
  @Consumes( {MediaType.WILDCARD} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully created folder." ),
      @ResponseCode( code = 403, condition = "Forbidden." ),
      @ResponseCode( code = 409, condition = "Path already exists." ),
      @ResponseCode( code = 500, condition = "Server Error." )} )
  public Response doCreateDirs( @PathParam( "pathId" ) String pathId ) {
    try {
      if ( fileService.doCreateDirSafe( pathId ) ) {
        return buildOkResponse();
      } else {
        return Response.status( Response.Status.CONFLICT ).entity( "couldNotCreateFolderDuplicate" ).build();
      }
    } catch ( FileService.InvalidNameException e ) {
      return Response.status( Response.Status.FORBIDDEN ).entity( "containsIllegalCharacters" ).build();
    } catch ( Throwable t ) {
      return buildServerErrorResponse( t.getMessage() );
    }
  }

  /**
   * This method is used to determine whether versioning should be active for the given path
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/:jmeter-test:test_file_1.ktr/versioningConfiguration
   * </pre>
   * </p>
   *
   * @param pathId Colon separated path for the repository file.
   * @return The Versioning Configuration applicable to the path submitted
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   * &lt;fileVersioningConfiguration&gt;
   * &lt;versionCommentEnabled&gt;true&lt;/versionCommentEnabled&gt;
   * &lt;versioningEnabled&gt;true&lt;/versioningEnabled&gt;
   * &lt;/fileVersioningConfiguration&gt;
   * </pre>
   */
  @GET
  @Path( "{pathId : .+}/versioningConfiguration" )
  @Produces( {MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Successfully returns the versioning configuration" )} )
  public FileVersioningConfiguration doVersioningConfiguration( @PathParam( "pathId" ) String pathId ) {
    IRepositoryVersionManager repositoryVersionManager = PentahoSystem.get( IRepositoryVersionManager.class );
    String path = FileUtils.idToPath( pathId );
    return new FileVersioningConfiguration(
        repositoryVersionManager.isVersioningEnabled( path ),
        repositoryVersionManager.isVersionCommentEnabled( path ) );
  }

  /**
   * Validates if a current user is authorized to download content from the given dir.
   *
   * <p><b>Example Request:</b><br />
   * GET pentaho/api/repo/files/canDownload
   * </p>
   *
   * @param dirPath to be validated for download action for the current user.
   * @return A boolean response based on the current user being authorized to download within the system.
   *
   * <p><b>Example Response:</b></p>
   * <pre function="syntax.xml">
   *     false
   * </pre>
   */
  @GET
  @Path( "/canDownload" )
  @Produces( {MediaType.TEXT_PLAIN} )
  @StatusCodes( {
      @ResponseCode( code = 200, condition = "Returns a boolean response." )
  } )
  public Response canDownload( @QueryParam( "dirPath" ) @DefaultValue( "" ) String dirPath ) {
    return Response.ok( ( String.valueOf( SystemUtils.canDownload( dirPath ) ) ) ).build();
  }

  /**
   * Validates if a current user is authorized to upload content to the given dir.
   * <p>
   * <b>Example Request:</b><br>
   * GET pentaho/api/repo/files/canUpload?dirPath=/public/new-report&ignoreUploadDirExistenceChecks=true
   * <p>
   * <b>Example Response:</b><br>
   * <code>false</code>
   *
   * @param dirPath                        The path to be validated for upload action for the current user.
   *                                       If not specified, only the user roles authorization is checked.
   *                                       Default is an empty string.
   * @param ignoreUploadDirExistenceChecks If {@code true}, skips checks to see if the upload folder exists
   *                                       and if the user has write access to it.
   *                                       It is useful when the upload folder is being created, or the ACL will change,
   *                                       as part of the upload operation.
   *                                       Default is {@code false}.
   * @return A boolean response based on the current user being authorized to upload to the given folder path.
   */
  @GET
  @Path( "/canUpload" )
  @Produces( {MediaType.TEXT_PLAIN} )
  @StatusCodes( {
    @ResponseCode( code = 200, condition = "Returns a boolean response." )
  } )
  public Response canUpload( @QueryParam( "dirPath" ) @DefaultValue( "" ) String dirPath,
                             @QueryParam( "ignoreUploadDirExistenceChecks" ) @DefaultValue( "false" )
                             boolean ignoreUploadDirExistenceChecks ) {
    return Response.ok( ( String.valueOf( SystemUtils.canUpload( dirPath, ignoreUploadDirExistenceChecks ) ) ) )
      .build();
  }

  protected boolean isPathValid( String path ) {
    return fileService.isPathValid( path );
  }

  public RepositoryDownloadWhitelist getWhitelist() {
    if ( whitelist == null ) {
      whitelist = new RepositoryDownloadWhitelist();
    }
    return whitelist;
  }

  public void setWhitelist( RepositoryDownloadWhitelist whitelist ) {
    this.whitelist = whitelist;
  }

  public static IAuthorizationPolicy getPolicy() {
    if ( policy == null ) {
      policy = PentahoSystem.get( IAuthorizationPolicy.class );
    }
    return policy;
  }

  public static IUnifiedRepository getRepository() {
    if ( repository == null ) {
      repository = PentahoSystem.get( IUnifiedRepository.class );
    }
    return repository;
  }

  public static DefaultUnifiedRepositoryWebService getRepoWs() {
    if ( repoWs == null ) {
      repoWs = new DefaultUnifiedRepositoryWebService();
    }
    return repoWs;
  }

  public void setConverterHandler( IRepositoryContentConverterHandler converterHandler ) {
    this.converterHandler = converterHandler;
  }

  public void setMimeResolver( IPlatformMimeResolver mimeResolver ) {
    this.mimeResolver = mimeResolver;
  }

  protected Response buildOkResponse() {
    return Response.ok().build();
  }

  protected Response buildOkResponse( String msg ) {
    return Response.ok( msg ).build();
  }

  protected Response buildPlainTextOkResponse( String msg ) {
    return Response.ok( msg, MediaType.TEXT_PLAIN ).build();
  }

  protected Response buildStatusResponse( Response.Status status ) {
    return Response.status( status ).build();
  }

  protected Response buildServerErrorResponse( Throwable t ) {
    return buildServerErrorResponse( t.getMessage() );
  }

  protected Response buildServerErrorResponse( String msg ) {
    return Response.serverError().entity( msg ).build();
  }

  protected Response buildSafeHtmlServerErrorResponse( Exception e ) {
    return Response.serverError()
        .entity( new SafeHtmlBuilder().appendEscapedLines( e.getLocalizedMessage() ).toSafeHtml().asString() ).build();
  }

  protected Response buildOkResponse( FileService.RepositoryFileToStreamWrapper wrapper ) {
    Response.ResponseBuilder builder = Response.ok( wrapper.getOutputStream() );

    if ( wrapper.getMimetype() != null ) {

      MediaType mediaType;
      try {
        mediaType = MediaType.valueOf( wrapper.getMimetype() );
      } catch ( IllegalArgumentException e ) {
        logger.warn( "Custom media type is used: " + wrapper.getMimetype(), e );
        //Downloadable type
        mediaType = MediaType.APPLICATION_OCTET_STREAM_TYPE;
      }

      builder = Response.ok( wrapper.getOutputStream(), mediaType );
    }

    return builder.header( "Content-Disposition", HttpMimeTypeListener.buildContentDispositionValue( wrapper
        .getRepositoryFile().getName(), false ) ).build();
  }

  protected Response buildZipOkResponse( FileService.DownloadFileWrapper wrapper ) {
    return Response.ok( wrapper.getOutputStream(), APPLICATION_ZIP + "; charset=UTF-8" )
        .header( "Content-Disposition", wrapper.getAttachment() ).build();
  }

  protected Response buildOkResponse( Object o, String s ) {
    return Response.ok( o, s ).build();
  }

  protected Exporter getExporter() {
    return new Exporter( repository );
  }

  protected FileInputStream getFileInputStream( File file ) throws FileNotFoundException {
    return new FileInputStream( file );
  }

  protected StreamingOutput getStreamingOutput( final InputStream is ) {
    return new StreamingOutput() {
      public void write( OutputStream output ) throws IOException {
        IOUtils.copy( is, output );
      }
    };
  }

  protected boolean hasParameterUi( RepositoryFile repositoryFile ) {
    return ( PentahoSystem.get( IPluginManager.class ).getContentGenerator(
        repositoryFile.getName().substring( repositoryFile.getName().lastIndexOf( '.' ) + 1 ), "parameterUi" )
        != null );
  }

  protected IContentGenerator getContentGenerator( RepositoryFile repositoryFile ) {
    return PentahoSystem.get( IPluginManager.class ).getContentGenerator(
        repositoryFile.getName().substring( repositoryFile.getName().lastIndexOf( '.' ) + 1 ), "parameter" );
  }

  protected SimpleParameterProvider getSimpleParameterProvider() {
    return new SimpleParameterProvider();
  }

  protected String encode( String s ) throws UnsupportedEncodingException {
    return URLEncoder.encode( s, "UTF-8" );
  }

  protected IPentahoSession getSession() {
    return PentahoSessionHolder.getSession();
  }

  protected ByteArrayOutputStream getByteArrayOutputStream() {
    return new ByteArrayOutputStream();
  }

  protected Document parseText( String text ) throws DocumentException {
    SAXReader reader = XMLParserFactoryProducer.getSAXReader( null );
    StringReader stringReader = new StringReader( text );
    return reader.read( stringReader );
  }

  protected Messages getMessagesInstance() {
    return Messages.getInstance();
  }

  private void checkCorrectExtension( String fileName ) {
    IRepositoryContentConverterHandler handler = PentahoSystem.get( IRepositoryContentConverterHandler.class );
    String ext = RepositoryFilenameUtils.getExtension( fileName );

    if ( handler != null && handler.getConverter( ext ) == null ) {
      throw new IllegalArgumentException( Messages.getInstance().getString( "FileResource.INCORRECT_EXTENSION", fileName ) );
    }
  }

  protected String getUserHomeFolder() {
    return ClientRepositoryPaths.getUserHomeFolderPath( PentahoSessionHolder.getSession().getName() );
  }

  /**
   * Checks if the given users and roles are valid, i.e. don't contain illegal characters.
   * Illegal characters may lead to repository corruption.
   * <p>
   * RFC 2253 - The names of security principal objects can contain all Unicode characters except the special LDAP
   * characters defined in RFC 2253. This list of special characters includes: a leading space; a trailing space;
   * and any of the following characters: # , + " \ < > ;
   *
   * @param acl the ACL containing the permissions we want to set
   * @return true if all users and roles are valid, false otherwise
   */
  @VisibleForTesting
  boolean validateUsersAndRoles( RepositoryFileAclDto acl ) {
    // start by checking the ACL owner
    if ( isBlank( acl.getOwner() ) ) {
      return false;
    }

    if ( acl.getOwner().equals( REPOSITORY_ADMIN_USERNAME ) ) {
      return true; // this is a special case when logged in as 'admin'
    }

    if ( !validateSecurityPrincipal( acl.getOwner() ) ) {
      return false;
    }

    // then check the ACL recipients
    for ( RepositoryFileAclAceDto dto : acl.getAces() ) {
      if ( isBlank( dto.getRecipient() ) ) {
        return false;
      }

      if ( !validateSecurityPrincipal( dto.getRecipient() ) ) {
        return false;
      }
    }
    return true; // if all users and roles exist we end up here!
  }

  /**
   * Checks if all characters in the security principal name are valid.
   *
   * @param principal The security principal do validate
   * @return true if all characters are valid.
   */
  @VisibleForTesting
  boolean validateSecurityPrincipal( String principal ) {
    return !INVALID_SECURITY_PRINCIPAL_PATTERN.matcher( principal ).find();
  }
}
