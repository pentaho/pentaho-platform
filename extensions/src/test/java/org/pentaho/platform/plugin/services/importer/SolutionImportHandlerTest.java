/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2028-08-13
 ******************************************************************************/


package org.pentaho.platform.plugin.services.importer;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.logging.Log;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;
import org.mockito.ArgumentMatcher;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.security.userroledao.AlreadyExistsException;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mimetype.IMimeType;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.scheduler2.ICronJobTrigger;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobRequest;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.api.scheduler2.JobState;
import org.pentaho.platform.api.scheduler2.SchedulerException;
import org.pentaho.platform.api.usersettings.IAnyUserSettingService;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.importexport.ExportManifestUserSetting;
import org.pentaho.platform.plugin.services.importexport.ImportSession;
import org.pentaho.platform.plugin.services.importexport.ImportSession.ManifestFile;
import org.pentaho.platform.plugin.services.importexport.ImportSource.IRepositoryFileBundle;
import org.pentaho.platform.plugin.services.importexport.RepositoryFileBundle;
import org.pentaho.platform.plugin.services.importexport.RoleExport;
import org.pentaho.platform.plugin.services.importexport.UserExport;
import org.pentaho.platform.plugin.services.importexport.exportManifest.ExportManifest;
import org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.DatabaseConnection;
import org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.ExportManifestMetaStore;
import org.pentaho.platform.plugin.services.messages.Messages;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.pentaho.platform.security.policy.rolebased.actions.SchedulerAction;

import javax.ws.rs.core.Response;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SolutionImportHandlerTest {

  private SolutionImportHandler importHandler;

  private IUserRoleDao userRoleDao;
  private IUnifiedRepository repository;
  private IRoleAuthorizationPolicyRoleBindingDao roleAuthorizationPolicyRoleBindingDao;
  private IPlatformMimeResolver mockMimeResolver;
  private Log logger;

  @Before
  public void setUp() throws Exception {
    userRoleDao = mockToPentahoSystem( IUserRoleDao.class );
    repository = mockToPentahoSystem( IUnifiedRepository.class );
    roleAuthorizationPolicyRoleBindingDao = mockToPentahoSystem( IRoleAuthorizationPolicyRoleBindingDao.class );

    List<IMimeType> mimeTypes = new ArrayList<>();
    try ( MockedStatic<PentahoSystem> pentahoSystemMockedStatic = Mockito.mockStatic( PentahoSystem.class ) ) {
      mockMimeResolver = mock( IPlatformMimeResolver.class );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( IPlatformMimeResolver.class ) )
        .thenReturn( mockMimeResolver );
      importHandler = spy( new SolutionImportHandler( mimeTypes ) );
    }

    logger = mock( Log.class );
    when( importHandler.getImportSession() ).thenReturn( mock( ImportSession.class ) );
    when( importHandler.getLogger() ).thenReturn( logger );
  }

  private <T> T mockToPentahoSystem( Class<T> cl ) {
    T t = mock( cl );
    PentahoSystem.registerObject( t );
    return t;
  }

  @Test
  public void testImportUsers_oneUserManyRoles() {
    List<UserExport> users = new ArrayList<>();
    UserExport user = new UserExport();
    user.setUsername( "scrum master" );
    user.setRole( "coder" );
    user.setRole( "product owner" );
    user.setRole( "cat herder" );
    user.setPassword( "password" );
    users.add( user );

    Map<String, List<String>> rolesToUsers = importHandler.importUsers( users );

    Assert.assertEquals( 3, rolesToUsers.size() );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "coder" ).get( 0 ) );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "product owner" ).get( 0 ) );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "cat herder" ).get( 0 ) );

    String[] strings = {};

    verify( userRoleDao ).createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) );

    // should not set the password or roles explicitly if the createUser worked
    verify( userRoleDao, never() )
      .setUserRoles( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.any( strings.getClass() ) );
    verify( userRoleDao, never() )
      .setPassword( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ) );
  }

  @Test
  public void testImportUsers_manyUserManyRoles() {
    List<UserExport> users = new ArrayList<>();
    UserExport user = new UserExport();
    user.setUsername( "scrum master" );
    user.setRole( "coder" );
    user.setRole( "product owner" );
    user.setRole( "cat herder" );
    user.setPassword( "password" );
    users.add( user );

    UserExport user2 = new UserExport();
    user2.setUsername( "the dude" );
    user2.setRole( "coder" );
    user2.setRole( "awesome" );
    user2.setPassword( "password" );
    users.add( user2 );

    Map<String, List<String>> rolesToUsers = importHandler.importUsers( users );

    Assert.assertEquals( 4, rolesToUsers.size() );
    Assert.assertEquals( 2, rolesToUsers.get( "coder" ).size() );
    Assert.assertEquals( 1, rolesToUsers.get( "product owner" ).size() );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "product owner" ).get( 0 ) );
    Assert.assertEquals( 1, rolesToUsers.get( "cat herder" ).size() );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "cat herder" ).get( 0 ) );
    Assert.assertEquals( 1, rolesToUsers.get( "awesome" ).size() );
    Assert.assertEquals( "the dude", rolesToUsers.get( "awesome" ).get( 0 ) );

    String[] strings = {};

    verify( userRoleDao ).createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) );

    verify( userRoleDao ).createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "the dude" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) );

    // should not set the password or roles explicitly if the createUser worked
    verify( userRoleDao, never() )
      .setUserRoles( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.any( strings.getClass() ) );
    verify( userRoleDao, never() )
      .setPassword( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ) );
  }

  @Test
  public void testImportUsers_userAlreadyExists() {
    List<UserExport> users = new ArrayList<>();
    UserExport user = new UserExport();
    user.setUsername( "scrum master" );
    user.setRole( "coder" );
    user.setPassword( "password" );
    users.add( user );
    String[] strings = {};

    when( userRoleDao.createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) ) ).thenThrow( new AlreadyExistsException( "already there" ) );

    importHandler.setOverwriteFile( true );
    Map<String, List<String>> rolesToUsers = importHandler.importUsers( users );

    Assert.assertEquals( 1, rolesToUsers.size() );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "coder" ).get( 0 ) );

    verify( userRoleDao ).createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) );

    // should set the password or roles explicitly if the createUser failed
    verify( userRoleDao )
      .setUserRoles( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.any( strings.getClass() ) );
    verify( userRoleDao ).setPassword( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ) );
  }

  @Test
  public void testImportUsers_userAlreadyExists_overwriteFalse() {
    List<UserExport> users = new ArrayList<>();
    UserExport user = new UserExport();
    user.setUsername( "scrum master" );
    user.setRole( "coder" );
    user.setPassword( "password" );
    users.add( user );
    String[] strings = {};

    when( userRoleDao.createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) ) ).thenThrow( new AlreadyExistsException( "already there" ) );

    importHandler.setOverwriteFile( false );
    Map<String, List<String>> rolesToUsers = importHandler.importUsers( users );

    Assert.assertEquals( 1, rolesToUsers.size() );
    Assert.assertEquals( "scrum master", rolesToUsers.get( "coder" ).get( 0 ) );

    verify( userRoleDao ).createUser(
      ArgumentMatchers.any( ITenant.class ),
      ArgumentMatchers.eq( "scrum master" ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( strings.getClass() ) );

    // should set the password or roles explicitly if the createUser failed
    verify( userRoleDao, never() )
      .setUserRoles( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.any( strings.getClass() ) );
    verify( userRoleDao, never() )
      .setPassword( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ) );
  }

  @Test
  public void testImportRoles() {
    String roleName = "ADMIN";
    List<String> permissions = new ArrayList<>();

    RoleExport role = new RoleExport();
    role.setRolename( roleName );
    role.setPermission( permissions );

    List<RoleExport> roles = new ArrayList<>();
    roles.add( role );

    Map<String, List<String>> roleToUserMap = new HashMap<>();
    final List<String> adminUsers = new ArrayList<>();
    adminUsers.add( "admin" );
    adminUsers.add( "root" );
    roleToUserMap.put( roleName, adminUsers );

    String[] userStrings = adminUsers.toArray( new String[] {} );

    importHandler.importRoles( roles, roleToUserMap );

    verify( userRoleDao ).createRole( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.eq( roleName ), ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( userStrings.getClass() ) );
    verify( roleAuthorizationPolicyRoleBindingDao )
      .setRoleBindings( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.eq( roleName ),
        ArgumentMatchers.eq( permissions ) );
  }

  @Test
  public void testImportRoles_roleAlreadyExists() {
    String roleName = "ADMIN";
    List<String> permissions = new ArrayList<>();

    RoleExport role = new RoleExport();
    role.setRolename( roleName );
    role.setPermission( permissions );

    List<RoleExport> roles = new ArrayList<>();
    roles.add( role );

    Map<String, List<String>> roleToUserMap = new HashMap<>();
    final List<String> adminUsers = new ArrayList<>();
    adminUsers.add( "admin" );
    adminUsers.add( "root" );
    roleToUserMap.put( roleName, adminUsers );

    String[] userStrings = adminUsers.toArray( new String[] {} );

    when( userRoleDao.createRole( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( userStrings.getClass() ) ) )
      .thenThrow( new AlreadyExistsException( "already there" ) );

    importHandler.setOverwriteFile( true );
    importHandler.importRoles( roles, roleToUserMap );

    verify( userRoleDao ).createRole( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( userStrings.getClass() ) );

    // even if the roles exists, make sure we set the permissions on it Mockito.anyway... they might have changed
    verify( roleAuthorizationPolicyRoleBindingDao )
      .setRoleBindings( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.eq( roleName ), ArgumentMatchers.eq(
        permissions ) );

  }

  @Test
  public void testImportRoles_roleAlreadyExists_overwriteFalse() {
    String roleName = "ADMIN";
    List<String> permissions = new ArrayList<>();

    RoleExport role = new RoleExport();
    role.setRolename( roleName );
    role.setPermission( permissions );

    List<RoleExport> roles = new ArrayList<>();
    roles.add( role );

    Map<String, List<String>> roleToUserMap = new HashMap<>();
    final List<String> adminUsers = new ArrayList<>();
    adminUsers.add( "admin" );
    adminUsers.add( "root" );
    roleToUserMap.put( roleName, adminUsers );

    String[] userStrings = adminUsers.toArray( new String[] {} );

    when( userRoleDao.createRole( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( userStrings.getClass() ) ) )
      .thenThrow( new AlreadyExistsException( "already there" ) );

    importHandler.setOverwriteFile( false );
    importHandler.importRoles( roles, roleToUserMap );

    verify( userRoleDao ).createRole( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ),
      ArgumentMatchers.any( userStrings.getClass() ) );

    // even if the roles exists, make sure we set the permissions on it Mockito.anyway... they might have changed
    verify( roleAuthorizationPolicyRoleBindingDao, never() )
      .setRoleBindings( ArgumentMatchers.any( ITenant.class ), ArgumentMatchers.eq( roleName ), ArgumentMatchers.eq(
        permissions ) );

  }

  @Test
  public void testImportMetaStore() {
    String path = "/path/to/file.zip";
    ExportManifestMetaStore manifestMetaStore = new ExportManifestMetaStore( path,
      "metastore",
      "description of the metastore" );
    importHandler.cachedImports = new HashMap<>();

    importHandler.importMetaStore( manifestMetaStore, true );
    Assert.assertEquals( 1, importHandler.cachedImports.size() );
    Assert.assertNotNull( importHandler.cachedImports.get( path ) );
  }

  @Test
  public void testImportMetaStore_nullMetastoreManifest() {
    ExportManifest manifest = spy( new ExportManifest() );

    importHandler.cachedImports = new HashMap<>();
    importHandler.importMetaStore( manifest.getMetaStore(), true );
    Assert.assertEquals( 0, importHandler.cachedImports.size() );
  }

  @Test
  public void testImportUserSettings() throws Exception {
    UserExport user = new UserExport();
    user.setUsername( "pentaho" );
    user.addUserSetting( new ExportManifestUserSetting( "theme", "crystal" ) );
    user.addUserSetting( new ExportManifestUserSetting( "language", "en_US" ) );
    IAnyUserSettingService userSettingService = mock( IAnyUserSettingService.class );
    PentahoSystem.registerObject( userSettingService );
    importHandler.setOverwriteFile( true );

    importHandler.importUserSettings( user );
    verify( userSettingService ).setUserSetting( "pentaho", "theme", "crystal" );
    verify( userSettingService ).setUserSetting( "pentaho", "language", "en_US" );
  }

  @Test
  public void testImportUserSettings_NoOverwrite() {
    UserExport user = new UserExport();
    user.setUsername( "pentaho" );
    user.addUserSetting( new ExportManifestUserSetting( "theme", "crystal" ) );
    user.addUserSetting( new ExportManifestUserSetting( "language", "en_US" ) );
    IAnyUserSettingService userSettingService = mock( IAnyUserSettingService.class );
    PentahoSystem.registerObject( userSettingService );
    importHandler.setOverwriteFile( false );

    IUserSetting existingSetting = mock( IUserSetting.class );
    when( userSettingService.getUserSetting( "pentaho", "theme", null ) ).thenReturn( existingSetting );
    when( userSettingService.getUserSetting( "pentaho", "language", null ) ).thenReturn( null );

    importHandler.importUserSettings( user );
    verify( userSettingService, never() ).setUserSetting( "pentaho", "theme", "crystal" );
    verify( userSettingService ).setUserSetting( "pentaho", "language", "en_US" );
    verify( userSettingService ).getUserSetting( "pentaho", "theme", null );
    verify( userSettingService ).getUserSetting( "pentaho", "language", null );
  }

  @Test
  public void testImportGlobalUserSetting() {
    importHandler.setOverwriteFile( true );
    List<ExportManifestUserSetting> settings = new ArrayList<>();
    settings.add( new ExportManifestUserSetting( "language", "en_US" ) );
    settings.add( new ExportManifestUserSetting( "showHiddenFiles", "false" ) );
    IUserSettingService userSettingService = mock( IUserSettingService.class );
    PentahoSystem.registerObject( userSettingService );

    importHandler.importGlobalUserSettings( settings );

    verify( userSettingService ).setGlobalUserSetting( "language", "en_US" );
    verify( userSettingService ).setGlobalUserSetting( "showHiddenFiles", "false" );
    verify( userSettingService, never() )
      .getGlobalUserSetting( ArgumentMatchers.nullable( String.class ), ArgumentMatchers.nullable( String.class ) );
  }

  @Test
  public void testImportGlobalUserSetting_noOverwrite() {
    importHandler.setOverwriteFile( false );
    List<ExportManifestUserSetting> settings = new ArrayList<>();
    settings.add( new ExportManifestUserSetting( "language", "en_US" ) );
    settings.add( new ExportManifestUserSetting( "showHiddenFiles", "false" ) );
    IUserSettingService userSettingService = mock( IUserSettingService.class );
    PentahoSystem.registerObject( userSettingService );
    IUserSetting setting = mock( IUserSetting.class );
    when( userSettingService.getGlobalUserSetting( "language", null ) ).thenReturn( null );
    when( userSettingService.getGlobalUserSetting( "showHiddenFiles", null ) ).thenReturn( setting );

    importHandler.importGlobalUserSettings( settings );

    verify( userSettingService ).setGlobalUserSetting( "language", "en_US" );
    verify( userSettingService, never() )
      .setGlobalUserSetting( ArgumentMatchers.eq( "showHiddenFiles" ), ArgumentMatchers.nullable( String.class ) );
    verify( userSettingService ).getGlobalUserSetting( "language", null );
    verify( userSettingService ).getGlobalUserSetting( "showHiddenFiles", null );

  }

  @Test
  @Ignore
  public void testImportSchedules() throws Exception {
    List<IJobScheduleRequest> schedules = new ArrayList<>();
    IJobScheduleRequest scheduleRequest = Mockito.spy( new FakeJobSchedluerRequest() );
    schedules.add( scheduleRequest );

    Response response = mock( Response.class );
    when( response.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
    when( response.getEntity() ).thenReturn( "job id" );

    doReturn( response ).when( importHandler )
      .createSchedulerJob( ArgumentMatchers.any( ISchedulerResource.class ), ArgumentMatchers.eq( scheduleRequest ) );

    try ( MockedStatic<PentahoSystem> pentahoSystemMockedStatic = Mockito.mockStatic( PentahoSystem.class );
          MockedStatic<PentahoSessionHolder> pentahoSessionHolderMockedStatic = Mockito.mockStatic( PentahoSessionHolder.class ) ) {
      IAuthorizationPolicy iAuthorizationPolicyMock = mock( IAuthorizationPolicy.class );
      IScheduler iSchedulerMock = mock( IScheduler.class );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IAuthorizationPolicy.class ) ) )
        .thenReturn( iAuthorizationPolicyMock );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IScheduler.class ), ArgumentMatchers.anyString(), ArgumentMatchers.eq( null ) ) )
        .thenReturn( iSchedulerMock );
      when( iSchedulerMock.getStatus() ).thenReturn( mock( IScheduler.SchedulerStatus.class ) );
      pentahoSessionHolderMockedStatic.when( PentahoSessionHolder::getSession )
        .thenReturn( mock( IPentahoSession.class ) );

      importHandler.importSchedules( schedules );

      verify( importHandler )
        .createSchedulerJob( ArgumentMatchers.any( ISchedulerResource.class ), ArgumentMatchers.eq( scheduleRequest ) );
      Assert.assertEquals( 1, ImportSession.getSession().getImportedScheduleJobIds().size() );
    }
  }

  @Test
  @Ignore
  public void testImportSchedules_FailsToCreateSchedule() throws Exception {
    List<IJobScheduleRequest> schedules = new ArrayList<>();
    IJobScheduleRequest scheduleRequest = Mockito.spy( new FakeJobSchedluerRequest() );
    scheduleRequest.setInputFile( "/home/admin/scheduledTransform.ktr" );
    scheduleRequest.setOutputFile( "/home/admin/scheduledTransform*" );
    schedules.add( scheduleRequest );

    Mockito.doThrow( new IOException( "error creating schedule" ) ).when( importHandler ).createSchedulerJob(
      ArgumentMatchers.any( ISchedulerResource.class ), ArgumentMatchers.eq( scheduleRequest ) );

    try ( MockedStatic<PentahoSystem> pentahoSystemMockedStatic = Mockito.mockStatic( PentahoSystem.class );
          MockedStatic<PentahoSessionHolder> pentahoSessionHolderMockedStatic = Mockito.mockStatic( PentahoSessionHolder.class ) ) {
      IAuthorizationPolicy iAuthorizationPolicyMock = mock( IAuthorizationPolicy.class );
      IScheduler iSchedulerMock = mock( IScheduler.class );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IAuthorizationPolicy.class ) ) )
        .thenReturn( iAuthorizationPolicyMock );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IScheduler.class ), ArgumentMatchers.anyString(), ArgumentMatchers.eq( null ) ) )
        .thenReturn( iSchedulerMock );
      when( iSchedulerMock.getStatus() ).thenReturn( mock( IScheduler.SchedulerStatus.class ) );
      pentahoSessionHolderMockedStatic.when( PentahoSessionHolder::getSession )
        .thenReturn( mock( IPentahoSession.class ) );

      importHandler.importSchedules( schedules );
      Assert.assertEquals( 0, ImportSession.getSession().getImportedScheduleJobIds().size() );
    }
  }

  @Test
  @Ignore
  public void testImportSchedules_FailsToCreateScheduleWithSpace() throws Exception {
    List<IJobScheduleRequest> schedules = new ArrayList<>();
    IJobScheduleRequest scheduleRequest = Mockito.spy( new FakeJobSchedluerRequest() );
    scheduleRequest.setInputFile( "/home/admin/scheduled Transform.ktr" );
    scheduleRequest.setOutputFile( "/home/admin/scheduled Transform*" );
    schedules.add( scheduleRequest );

    ScheduleRequestMatcher throwMatcher =
      new ScheduleRequestMatcher( "/home/admin/scheduled Transform.ktr", "/home/admin/scheduled Transform*" );
    Mockito.doThrow( new IOException( "error creating schedule" ) ).when( importHandler ).createSchedulerJob(
      ArgumentMatchers.any( ISchedulerResource.class ), ArgumentMatchers.argThat( throwMatcher ) );

    Response response = mock( Response.class );
    when( response.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
    when( response.getEntity() ).thenReturn( "job id" );
    ScheduleRequestMatcher goodMatcher =
      new ScheduleRequestMatcher( "/home/admin/scheduled_Transform.ktr", "/home/admin/scheduled_Transform*" );
    doReturn( response ).when( importHandler ).createSchedulerJob( ArgumentMatchers.any( ISchedulerResource.class ),
      ArgumentMatchers.argThat( goodMatcher ) );

    try ( MockedStatic<PentahoSystem> pentahoSystemMockedStatic = Mockito.mockStatic( PentahoSystem.class );
    MockedStatic<PentahoSessionHolder> pentahoSessionHolderMockedStatic = Mockito.mockStatic( PentahoSessionHolder.class ) ) {
      IAuthorizationPolicy iAuthorizationPolicyMock = mock( IAuthorizationPolicy.class );
      IScheduler iSchedulerMock = mock( IScheduler.class );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IAuthorizationPolicy.class ) ) ).thenReturn( iAuthorizationPolicyMock );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IScheduler.class ), ArgumentMatchers.anyString(), ArgumentMatchers.eq( null ) ) )
        .thenReturn( iSchedulerMock );
      when( iSchedulerMock.getStatus() ).thenReturn( mock( IScheduler.SchedulerStatus.class ) );
      pentahoSessionHolderMockedStatic.when( PentahoSessionHolder::getSession ).thenReturn( mock( IPentahoSession.class ) );
      importHandler.importSchedules( schedules );
      verify( importHandler, times( 2 ) ).createSchedulerJob(
        ArgumentMatchers.any( ISchedulerResource.class ), ArgumentMatchers.any( IJobScheduleRequest.class ) );
      Assert.assertEquals( 1, ImportSession.getSession().getImportedScheduleJobIds().size() );
    }
  }

  @Test
  @Ignore
  public void testImportSchedules_FailsToCreateScheduleWithSpaceOnWindows() throws Exception {
    String sep = File.separator;
    System.setProperty( "file.separator", "\\" );
    List<IJobScheduleRequest> schedules = new ArrayList<>();
    IJobScheduleRequest scheduleRequest = Mockito.spy( new FakeJobSchedluerRequest() );
    scheduleRequest.setInputFile( "/home/admin/scheduled Transform.ktr" );
    scheduleRequest.setOutputFile( "/home/admin/scheduled Transform*" );
    schedules.add( scheduleRequest );

    ScheduleRequestMatcher throwMatcher =
      new ScheduleRequestMatcher( "/home/admin/scheduled Transform.ktr", "/home/admin/scheduled Transform*" );
    Mockito.doThrow( new IOException( "error creating schedule" ) ).when( importHandler ).createSchedulerJob(
      ArgumentMatchers.nullable( ISchedulerResource.class ), ArgumentMatchers.argThat( throwMatcher ) );

    Response response = mock( Response.class );
    when( response.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
    when( response.getEntity() ).thenReturn( "job id" );
    ScheduleRequestMatcher goodMatcher =
      new ScheduleRequestMatcher( "/home/admin/scheduled_Transform.ktr", "/home/admin/scheduled_Transform*" );
    doReturn( response ).when( importHandler ).createSchedulerJob( ArgumentMatchers.nullable( ISchedulerResource.class ),
      ArgumentMatchers.argThat( goodMatcher ) );

    try ( MockedStatic<PentahoSystem> pentahoSystemMockedStatic = Mockito.mockStatic( PentahoSystem.class );
          MockedStatic<PentahoSessionHolder> pentahoSessionHolderMockedStatic = Mockito.mockStatic( PentahoSessionHolder.class ) ) {
      IAuthorizationPolicy iAuthorizationPolicyMock = mock( IAuthorizationPolicy.class );
      IScheduler iSchedulerMock = mock( IScheduler.class );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IAuthorizationPolicy.class ) ) )
        .thenReturn( iAuthorizationPolicyMock );
      pentahoSystemMockedStatic.when( () -> PentahoSystem.get( ArgumentMatchers.eq( IScheduler.class ), ArgumentMatchers.anyString(), ArgumentMatchers.eq( null ) ) )
        .thenReturn( iSchedulerMock );
      when( iSchedulerMock.getStatus() ).thenReturn( mock( IScheduler.SchedulerStatus.class ) );
      pentahoSessionHolderMockedStatic.when( PentahoSessionHolder::getSession )
        .thenReturn( mock( IPentahoSession.class ) );

      importHandler.importSchedules( schedules );
      verify( importHandler, times( 2 ) )
        .createSchedulerJob( ArgumentMatchers.nullable( ISchedulerResource.class ), ArgumentMatchers.nullable( IJobScheduleRequest.class ) );
      Assert.assertEquals( 1, ImportSession.getSession().getImportedScheduleJobIds().size() );
      System.setProperty( "file.separator", sep );
    }
  }

  @Test
  public void testScheduleImportRestartsPreviouslyRunningSchedulerDirectly() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      // The authorized resource start can silently do nothing after the restore session expires.
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      fixture.run();
      verify( fixture.scheduler ).pause();
      verify( fixture.resource, never() ).pause();
      verify( fixture.scheduler ).start();
      verify( fixture.scheduler, times( 2 ) ).getStatus();
      verify( fixture.resource, never() ).start();
      Assert.assertEquals( Collections.singletonList( "job-id" ),
        new ArrayList<>( ImportSession.getSession().getImportedScheduleJobIds() ) );
    }
  }

  @Test
  public void testScheduleImportUsesAuthorizedStartWhenNotPreviouslyRunning() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.run();
      verify( fixture.resource ).start();
      verify( fixture.scheduler, never() ).start();
    }
  }

  @Test
  public void testScheduleImportUsesAuthorizedStartWhenInitialStatusUnavailable() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenThrow( new SchedulerException( "status unavailable" ) );
      fixture.run();
      verify( fixture.resource ).start();
      verify( fixture.scheduler, never() ).start();
    }
  }

  @Test
  public void testScheduleImportRestartsAfterPauseFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException failure = new IllegalStateException( "pause failed after changing state" );
      Mockito.doThrow( failure ).when( fixture.scheduler ).pause();
      Assert.assertSame( failure, fixture.failure() );
      verify( fixture.resource ).start();
      verify( fixture.resource, never() ).getJobsList();
    }
  }

  @Test
  public void testScheduleImportRestartsRunningSchedulerAfterPauseFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      RuntimeException failure = new IllegalStateException( "pause failed" );
      Mockito.doThrow( failure ).when( fixture.scheduler ).pause();
      Assert.assertSame( failure, fixture.failure() );
      verify( fixture.scheduler ).start();
      verify( fixture.resource, never() ).start();
    }
  }

  @Test
  public void testScheduleImportUnauthorizedCallerDoesNotResumeAnAdministratorPause() throws Exception {
    // A caller that may not schedule never pauses anything, so it must not restart anything either: a pause made by an
    // administrator meanwhile must stay in place.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.policy.isAllowed( SchedulerAction.NAME ) ).thenReturn( false );
      when( fixture.scheduler.getStatus() )
        .thenReturn( IScheduler.SchedulerStatus.RUNNING, IScheduler.SchedulerStatus.PAUSED );
      fixture.run();
      fixture.verifyNeitherPausedNorRestarted();
      Assert.assertEquals( Collections.singletonList( "job-id" ),
        new ArrayList<>( ImportSession.getSession().getImportedScheduleJobIds() ) );
    }
  }

  @Test
  public void testScheduleImportUnauthorizedCallerFailureNeitherPausesNorRestarts() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.restore();
      RuntimeException failure = new IllegalStateException( "not allowed to schedule" );
      when( fixture.resource.getJobsList() ).thenThrow( failure );
      when( fixture.policy.isAllowed( SchedulerAction.NAME ) ).thenReturn( false );
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      Assert.assertSame( failure, fixture.failure() );
      fixture.verifyNeitherPausedNorRestarted();
      // Nothing was paused, so the restore log must not claim the scheduler was paused or restarted.
      verify( logger, never() ).debug( "Pausing the scheduler before the start of the restore process" );
      verify( logger, never() ).debug( "Successfully paused the scheduler" );
      verify( logger, never() ).debug( "Successfully started the scheduler" );
    }
  }

  @Test
  public void testScheduleImportMissingAuthorizationPolicyNeitherPausesNorRestarts() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.system.when( () -> PentahoSystem.get( IAuthorizationPolicy.class ) ).thenReturn( null );
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      fixture.run();
      fixture.verifyNeitherPausedNorRestarted();
    }
  }

  @Test
  public void testScheduleImportFailingAuthorizationCheckNeitherPausesNorRestarts() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.policy.isAllowed( SchedulerAction.NAME ) )
        .thenThrow( new IllegalStateException( "no authentication" ) );
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      fixture.run();
      fixture.verifyNeitherPausedNorRestarted();
    }
  }

  @Test
  public void testScheduleImportAuthorizationIsCheckedBeforePausing() throws Exception {
    // Ownership of the pause is decided up front, so losing the authorization during the import (for example when a
    // restore's session expires) still lets the import restart the scheduler it paused.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      when( fixture.policy.isAllowed( SchedulerAction.NAME ) ).thenReturn( true, false );
      fixture.run();
      InOrder inOrder = Mockito.inOrder( fixture.policy, fixture.scheduler );
      inOrder.verify( fixture.policy ).isAllowed( "org.pentaho.scheduler.manage" );
      inOrder.verify( fixture.scheduler ).pause();
      inOrder.verify( fixture.scheduler ).start();
      verify( fixture.policy, times( 1 ) ).isAllowed( SchedulerAction.NAME );
      verify( fixture.resource, never() ).pause();
      verify( fixture.resource, never() ).start();
    }
  }

  @Test
  public void testScheduleImportAuthorizationGrantedAfterTheDecisionNeitherPausesNorRestarts() throws Exception {
    // The pause does not go through SchedulerResource.pause(), whose own authorization check could disagree with the
    // decision taken here and pause a scheduler this import would then not restart.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      when( fixture.policy.isAllowed( SchedulerAction.NAME ) ).thenReturn( false, true );
      fixture.run();
      verify( fixture.policy, times( 1 ) ).isAllowed( SchedulerAction.NAME );
      fixture.verifyNeitherPausedNorRestarted();
    }
  }

  @Test
  public void testScheduleImportAuthorizedImportOfAPausedSchedulerUsesTheAuthorizedRestart() throws Exception {
    // The scheduler was already paused before the import, so this import does not own the pause and keeps the
    // authorization-checked restart.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.run();
      verify( fixture.scheduler ).pause();
      verify( fixture.resource, never() ).pause();
      verify( fixture.scheduler, never() ).start();
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportCheckedPauseFailureIsWrappedAndStillRestarts() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      SchedulerException pauseFailure = new SchedulerException( "quartz cannot enter standby" );
      Mockito.doThrow( pauseFailure ).when( fixture.scheduler ).pause();
      Assert.assertSame( pauseFailure, fixture.failure().getCause() );
      verify( fixture.scheduler ).start();
      verify( fixture.resource, never() ).createJob( ArgumentMatchers.any( IJobScheduleRequest.class ) );
    }
  }

  @Test
  public void testScheduleImportRestartsAfterJobLookupFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException failure = new IllegalStateException( "lookup failed" );
      when( fixture.resource.getJobsList() ).thenThrow( failure );
      Assert.assertSame( failure, fixture.failure() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportRestartsAfterPausedLoggingFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.restore();
      RuntimeException failure = new IllegalStateException( "restore log closed" );
      Mockito.doThrow( failure ).when( logger ).debug( "Successfully paused the scheduler" );
      Assert.assertSame( failure, fixture.failure() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportRestartsAfterSummaryLoggingFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.restore();
      RuntimeException failure = new IllegalStateException( "summary failed" );
      Mockito.doThrow( failure ).when( logger ).info( Messages.getInstance()
        .getString( "SolutionImportHandler.INFO_SUCCESSFUL_SCHEDULE_IMPORT_COUNT", 1, 1 ) );
      Assert.assertSame( failure, fixture.failure() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportPreservesImportAndSuppressedRestartAndLoggingFailures() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException original = new IllegalStateException( "lookup failed" );
      RuntimeException restart = new IllegalStateException( "restart failed" );
      RuntimeException logging = new IllegalStateException( "log failed" );
      when( fixture.resource.getJobsList() ).thenThrow( original );
      Mockito.doThrow( restart ).when( fixture.resource ).start();
      Mockito.doThrow( logging ).when( logger ).error( fixture.restartMessage(), restart );
      Assert.assertSame( original, fixture.failure() );
      Assert.assertArrayEquals( new Throwable[] { restart }, original.getSuppressed() );
      Assert.assertArrayEquals( new Throwable[] { logging }, restart.getSuppressed() );
    }
  }

  @Test
  public void testScheduleImportDoesNotSuppressAnExceptionOntoItself() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException shared = new IllegalStateException( "shared failure" );
      Mockito.doThrow( shared ).when( fixture.scheduler ).pause();
      Mockito.doThrow( shared ).when( fixture.resource ).start();
      Mockito.doThrow( shared ).when( logger ).error( fixture.restartMessage(), shared );
      Assert.assertSame( shared, fixture.failure() );
      Assert.assertEquals( 0, shared.getSuppressed().length );
    }
  }

  @Test
  public void testScheduleImportPropagatesRestartFailureAfterSuccessfulImport() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException restart = new IllegalStateException( "restart failed" );
      RuntimeException logging = new IllegalStateException( "log failed" );
      Mockito.doThrow( restart ).when( fixture.resource ).start();
      Mockito.doThrow( logging ).when( logger ).error( fixture.restartMessage(), restart );
      Assert.assertSame( restart, fixture.failure() );
      Assert.assertArrayEquals( new Throwable[] { logging }, restart.getSuppressed() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportRejectsNonRunningStateAfterDirectRestart() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() )
        .thenReturn( IScheduler.SchedulerStatus.RUNNING, IScheduler.SchedulerStatus.PAUSED );
      RuntimeException failure = fixture.failure();
      Assert.assertEquals( "The scheduler is PAUSED after being restarted", failure.getMessage() );
      verify( logger ).error( fixture.restartMessage(), failure );
      verify( fixture.resource, never() ).start();
    }
  }

  @Test
  public void testScheduleImportWrapsDirectRestartCheckedFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING );
      SchedulerException restart = new SchedulerException( "cannot restart" );
      Mockito.doThrow( restart ).when( fixture.scheduler ).start();
      Assert.assertSame( restart, fixture.failure().getCause() );
    }
  }

  @Test
  public void testScheduleImportPreservesFailureWhenRestartStatusCheckFails() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      SchedulerException status = new SchedulerException( "status unavailable after restart" );
      when( fixture.scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.RUNNING ).thenThrow( status );
      RuntimeException original = new IllegalStateException( "pause failed" );
      Mockito.doThrow( original ).when( fixture.scheduler ).pause();
      Assert.assertSame( original, fixture.failure() );
      Assert.assertEquals( 1, original.getSuppressed().length );
      Assert.assertSame( status, original.getSuppressed()[0].getCause() );
    }
  }

  @Test
  public void testScheduleImportIgnoresSuccessfulRestartLoggingFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.restore();
      Mockito.doThrow( new IllegalStateException( "debug failed" ) ).when( logger )
        .debug( "Successfully started the scheduler" );
      fixture.run();
      verify( logger, never() ).error( ArgumentMatchers.eq( fixture.restartMessage() ),
        ArgumentMatchers.any( Throwable.class ) );
    }
  }

  @Test
  public void testScheduleImportSuccessfulRestartLoggingDoesNotMaskImportFailure() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      fixture.restore();
      RuntimeException original = new IllegalStateException( "lookup failed" );
      when( fixture.resource.getJobsList() ).thenThrow( original );
      Mockito.doThrow( new IllegalStateException( "debug failed" ) ).when( logger )
        .debug( "Successfully started the scheduler" );
      Assert.assertSame( original, fixture.failure() );
      Assert.assertEquals( 0, original.getSuppressed().length );
    }
  }

  @Test
  public void testScheduleImportDoesNotCatchErrorsOrAttemptRecovery() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      Error error = new AssertionError( "fatal pause" );
      Mockito.doThrow( error ).when( fixture.scheduler ).pause();
      try {
        fixture.run();
        Assert.fail( "Expected original Error" );
      } catch ( Error thrown ) {
        Assert.assertSame( error, thrown );
      }
      verify( fixture.resource, never() ).start();
    }
  }

  @Test
  public void testScheduleImportDoesNotCatchRestartErrors() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      RuntimeException original = new IllegalStateException( "lookup failed" );
      when( fixture.resource.getJobsList() ).thenThrow( original );
      Error error = new AssertionError( "fatal restart" );
      Mockito.doThrow( error ).when( fixture.resource ).start();
      try {
        fixture.run();
        Assert.fail( "Expected restart Error" );
      } catch ( Error thrown ) {
        Assert.assertSame( error, thrown );
      }
      Assert.assertEquals( 0, original.getSuppressed().length );
      verify( logger, never() ).error( ArgumentMatchers.eq( fixture.restartMessage() ),
        ArgumentMatchers.any( Throwable.class ) );
    }
  }

  @Test
  public void testScheduleImportSkipsNullAndEmptyListsWithoutSchedulerLookup() throws Exception {
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      importHandler.importSchedules( null );
      importHandler.importSchedules( Collections.emptyList() );
      system.verifyNoInteractions();
    }
  }

  @Test
  public void testScheduleImportMissingSchedulerFailsClearlyBeforePausing() throws Exception {
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      List<IJobScheduleRequest> requests = Collections.singletonList( mock( IJobScheduleRequest.class ) );
      try {
        importHandler.importSchedules( requests );
        Assert.fail( "Expected missing scheduler failure" );
      } catch ( NullPointerException failure ) {
        Assert.assertEquals( "No IScheduler2 scheduler is registered", failure.getMessage() );
      }
    }
  }

  @Test
  public void testScheduleImportCreationFailureLogsCauseAndContinues() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      IOException failure = new IOException( "creation failed" );
      Mockito.doThrow( failure ).when( importHandler ).createSchedulerJob( fixture.resource, fixture.request );
      fixture.requests.add( fixture.newRequest() );
      fixture.run();
      verify( logger ).error( Messages.getInstance().getString(
        "SolutionImportHandler.ERROR_0001_ERROR_CREATING_SCHEDULE", "[ TestJob ] cause [ " + failure + " ]" ),
        failure );
      Assert.assertEquals( 1, ImportSession.getSession().getImportedScheduleJobIds().size() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportRetriesSpacesAndRecordsOnlySuccessfulJobs() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getInputFile() ).thenReturn( "/home/admin/scheduled Transform.ktr" );
      when( fixture.request.getOutputFile() ).thenReturn( "/home/admin/scheduled Transform*" );
      Mockito.doThrow( new IOException( "first attempt" ) ).doReturn( fixture.response ).when( importHandler )
        .createSchedulerJob( fixture.resource, fixture.request );
      fixture.run();
      verify( fixture.request ).setInputFile( "/home/admin/scheduled_Transform.ktr" );
      verify( fixture.request ).setOutputFile( "/home/admin/scheduled_Transform*" );
      verify( importHandler, times( 2 ) ).createSchedulerJob( fixture.resource, fixture.request );
      Assert.assertTrue( ImportSession.getSession().getImportedScheduleJobIds().contains( "job-id" ) );
    }
  }

  @Test
  public void testScheduleImportRetryFailureLogsRetryCauseAndContinues() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getOutputFile() ).thenReturn( "/home/admin/scheduled Transform*" );
      IOException retry = new IOException( "retry failed" );
      Mockito.doThrow( new IOException( "first attempt" ) ).doThrow( retry ).when( importHandler )
        .createSchedulerJob( fixture.resource, fixture.request );
      fixture.requests.add( fixture.newRequest() );
      fixture.run();
      verify( logger ).error( Messages.getInstance().getString(
        "SolutionImportHandler.ERROR_0001_ERROR_CREATING_SCHEDULE", "[ TestJob ] cause [ retry failed ]" ), retry );
      Assert.assertEquals( 1, ImportSession.getSession().getImportedScheduleJobIds().size() );
      verify( fixture.resource ).start();
    }
  }

  @Test
  public void testScheduleImportRetainsLineageOverwriteBehavior() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      IJobScheduleParam lineage = mock( IJobScheduleParam.class );
      when( lineage.getName() ).thenReturn( "lineage-id" );
      when( lineage.getValue() ).thenReturn( "lineage" );
      when( fixture.request.getJobParameters() ).thenReturn( Collections.singletonList( lineage ) );
      IJob existing = mock( IJob.class );
      when( existing.getJobId() ).thenReturn( "existing-id" );
      when( existing.getJobParams() ).thenReturn( Collections.singletonMap( "lineage-id", "lineage" ) );
      when( fixture.resource.getJobsList() ).thenReturn( Arrays.asList( existing, existing ) );
      fixture.run();
      verify( fixture.resource, never() ).createJob( fixture.request );
      importHandler.setOverwriteFile( true );
      IJobRequest removal = mock( IJobRequest.class );
      when( fixture.scheduler.createJobRequest() ).thenReturn( removal );
      fixture.run();
      verify( removal ).setJobId( "existing-id" );
      verify( fixture.resource ).removeJob( removal );
      verify( fixture.resource ).createJob( fixture.request );
    }
  }

  @Test
  public void testScheduleImportDoesNotRecordFailedOrEntitylessResponses() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.response.getStatus() ).thenReturn( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode() );
      when( fixture.response.getEntity() ).thenReturn( null );
      fixture.run();
      verify( logger ).error( Messages.getInstance()
        .getString( "SolutionImportHandler.ERROR_IMPORTING_SCHEDULE", "TestJob", "" ) );
      when( fixture.response.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
      fixture.run();
      Assert.assertTrue( ImportSession.getSession().getImportedScheduleJobIds().isEmpty() );
    }
  }

  @Test
  public void testCreateSchedulerJobHandlesNullSchedulerResponseAndEntity() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getJobState() ).thenReturn( JobState.PAUSED );
      Assert.assertNull( importHandler.createSchedulerJob( null, fixture.request ) );
      when( fixture.resource.createJob( fixture.request ) ).thenReturn( null );
      Assert.assertNull( importHandler.createSchedulerJob( fixture.resource, fixture.request ) );
      when( fixture.resource.createJob( fixture.request ) ).thenReturn( fixture.response );
      when( fixture.response.getEntity() ).thenReturn( null );
      Assert.assertSame( fixture.response, importHandler.createSchedulerJob( fixture.resource, fixture.request ) );
      verify( fixture.resource, never() ).pauseJob( ArgumentMatchers.any( IJobRequest.class ) );
    }
  }

  @Test
  public void testCreateSchedulerJobPreservesPausedState() throws Exception {
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getJobState() ).thenReturn( JobState.PAUSED );
      IJobRequest job = mock( IJobRequest.class );
      when( fixture.scheduler.createJobRequest() ).thenReturn( job );
      Assert.assertSame( fixture.response, importHandler.createSchedulerJob( fixture.resource, fixture.request ) );
      verify( job ).setJobId( "job-id" );
      verify( fixture.resource ).pauseJob( job );
    }
  }

  @Test
  public void testCreateSchedulerJobPausedStateFailedCreationDoesNotPauseTheErrorMessage() throws Exception {
    // SchedulerResource.createJob() reports a failure as HTTP 500 with the error message as its entity.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getJobState() ).thenReturn( JobState.PAUSED );
      when( fixture.response.getStatus() ).thenReturn( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode() );
      when( fixture.response.getEntity() ).thenReturn( "input file not found" );
      Assert.assertSame( fixture.response, importHandler.createSchedulerJob( fixture.resource, fixture.request ) );
      verify( fixture.resource, never() ).pauseJob( ArgumentMatchers.any( IJobRequest.class ) );
    }
  }

  @Test
  public void testScheduleImportFailedCreationOfAPausedScheduleReportsTheServerError() throws Exception {
    // The creation error must reach the import log instead of being replaced by a failure to pause a job whose id is
    // that error message.
    try ( ScheduleImportFixture fixture = new ScheduleImportFixture() ) {
      when( fixture.request.getJobState() ).thenReturn( JobState.PAUSED );
      when( fixture.response.getStatus() ).thenReturn( Response.Status.INTERNAL_SERVER_ERROR.getStatusCode() );
      when( fixture.response.getEntity() ).thenReturn( "input file not found" );
      when( fixture.scheduler.createJobRequest() ).thenReturn( mock( IJobRequest.class ) );
      Mockito.doThrow( new IllegalStateException( "no job with that id" ) ).when( fixture.resource )
        .pauseJob( ArgumentMatchers.any( IJobRequest.class ) );
      fixture.run();
      verify( fixture.resource, never() ).pauseJob( ArgumentMatchers.any( IJobRequest.class ) );
      verify( logger ).error( Messages.getInstance()
        .getString( "SolutionImportHandler.ERROR_IMPORTING_SCHEDULE", "TestJob", "input file not found" ) );
      Assert.assertTrue( ImportSession.getSession().getImportedScheduleJobIds().isEmpty() );
    }
  }

  private class ScheduleImportFixture implements AutoCloseable {
    private final IScheduler scheduler = mock( IScheduler.class );
    private final ISchedulerResource resource = mock( ISchedulerResource.class );
    private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    private final Response response = mock( Response.class );
    private final IJobScheduleRequest request = newRequest();
    private final List<IJobScheduleRequest> requests = new ArrayList<>( Collections.singletonList( request ) );
    private final MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class );

    ScheduleImportFixture() throws Exception {
      system.when( () -> PentahoSystem.get( IScheduler.class, "IScheduler2", null ) ).thenReturn( scheduler );
      system.when( () -> PentahoSystem.get( IAuthorizationPolicy.class ) ).thenReturn( policy );
      when( policy.isAllowed( SchedulerAction.NAME ) ).thenReturn( true );
      when( scheduler.createSchedulerResource() ).thenReturn( resource );
      when( scheduler.getStatus() ).thenReturn( IScheduler.SchedulerStatus.PAUSED );
      when( resource.getJobsList() ).thenReturn( Collections.emptyList() );
      when( resource.createJob( ArgumentMatchers.any( IJobScheduleRequest.class ) ) ).thenReturn( response );
      when( response.getStatus() ).thenReturn( Response.Status.OK.getStatusCode() );
      when( response.getEntity() ).thenReturn( "job-id" );
    }

    IJobScheduleRequest newRequest() {
      IJobScheduleRequest job = mock( IJobScheduleRequest.class );
      when( job.getJobName() ).thenReturn( "TestJob" );
      when( job.getJobState() ).thenReturn( JobState.NORMAL );
      when( job.getInputFile() ).thenReturn( "/home/admin/test.prpt" );
      when( job.getOutputFile() ).thenReturn( "/home/admin/test.*" );
      when( job.getJobParameters() ).thenReturn( Collections.emptyList() );
      return job;
    }

    void restore() throws Exception {
      Field field = SolutionImportHandler.class.getDeclaredField( "isPerformingRestore" );
      field.setAccessible( true );
      field.setBoolean( importHandler, true );
    }

    void run() throws Exception {
      importHandler.importSchedules( requests );
    }

    RuntimeException failure() throws Exception {
      try {
        run();
        Assert.fail( "Expected schedule import failure" );
        return null;
      } catch ( RuntimeException failure ) {
        return failure;
      }
    }

    void verifyNeitherPausedNorRestarted() throws Exception {
      verify( scheduler, never() ).pause();
      verify( resource, never() ).pause();
      verify( scheduler, never() ).start();
      verify( resource, never() ).start();
    }

    String restartMessage() {
      return Messages.getInstance().getString( "SolutionImportHandler.ERROR_0002_SCHEDULER_RESTART_FAILED" );
    }

    @Override public void close() {
      system.close();
    }
  }

  private static class ScheduleRequestMatcher implements ArgumentMatcher<IJobScheduleRequest> {
    private final String input;
    private final String output;

    public ScheduleRequestMatcher( String input, String output ) {
      this.input = input;
      this.output = output;
    }

    @Override public boolean matches( IJobScheduleRequest jsr ) {
      boolean matchedInput = input.equals( FilenameUtils.separatorsToUnix( jsr.getInputFile() ) );
      boolean matchedOutput = output.equals( FilenameUtils.separatorsToUnix( jsr.getOutputFile() ) );
      return matchedInput && matchedOutput;
    }
  }

  @Test
  public void testGetFile() {
    RepositoryFileImportBundle importBundle = new RepositoryFileImportBundle();
    importBundle.setPath( "/BASE_PATH/" );

    RepositoryFile repoFile = new RepositoryFile.Builder( "FILE_NAME" ).build();
    IRepositoryFileBundle fileBundle = new RepositoryFileBundle( repoFile, null, "parentDir", null, "UTF-8", null );
    fileBundle.setPath( "SUB_PATH/" );

    RepositoryFile expectedFile = new RepositoryFile.Builder( "EXPECTED_FILE" ).build();
    when( repository.getFile( "/BASE_PATH/SUB_PATH/FILE_NAME" ) ).thenReturn( expectedFile );
  }

  @Test
  public void testIsFileHidden() {
    IMimeType hiddenMime = mock( IMimeType.class );
    IMimeType visibleMime = mock( IMimeType.class );
    when( hiddenMime.isHidden() ).thenReturn( true );
    when( visibleMime.isHidden() ).thenReturn( false );
    ManifestFile manifestFile = mock( ManifestFile.class );
    RepositoryFile repoFile = new RepositoryFile.Builder( "FILE_NAME" ).hidden( true ).build();

    when( manifestFile.isFileHidden() ).thenReturn( true );
    Assert.assertTrue( importHandler.isFileHidden( repoFile, manifestFile, "SOURCE_PATH" ) );

    when( manifestFile.isFileHidden() ).thenReturn( false );
    Assert.assertFalse( importHandler.isFileHidden( repoFile, manifestFile, "SOURCE_PATH" ) );

    when( manifestFile.isFileHidden() ).thenReturn( null );
    Assert.assertTrue( importHandler.isFileHidden( repoFile, manifestFile, "SOURCE_PATH" ) );

    repoFile = new RepositoryFile.Builder( "FILE_NAME" ).hidden( false ).build();
    Assert.assertFalse( importHandler.isFileHidden( repoFile, manifestFile, "SOURCE_PATH" ) );

    when( mockMimeResolver.resolveMimeTypeForFileName( "SOURCE_PATH" ) ).thenReturn( hiddenMime );
    Assert.assertTrue( importHandler.isFileHidden( null, manifestFile, "SOURCE_PATH" ) );

    when( mockMimeResolver.resolveMimeTypeForFileName( "SOURCE_PATH" ) ).thenReturn( visibleMime );
    Assert.assertEquals( RepositoryFile.HIDDEN_BY_DEFAULT, importHandler.isFileHidden( null, manifestFile, "SOURCE_PATH" ) );
  }

  @Test
  public void testIsSchedulable() {
    ManifestFile manifestFile = mock( ManifestFile.class );
    RepositoryFile repoFile = new RepositoryFile.Builder( "FILE_NAME" ).schedulable( true ).build();

    when( manifestFile.isFileSchedulable() ).thenReturn( true );
    Assert.assertTrue( importHandler.isSchedulable( repoFile, manifestFile ) );

    when( manifestFile.isFileSchedulable() ).thenReturn( false );
    Assert.assertFalse( importHandler.isSchedulable( repoFile, manifestFile ) );

    when( manifestFile.isFileSchedulable() ).thenReturn( null );
    Assert.assertTrue( importHandler.isSchedulable( repoFile, manifestFile ) );

    Assert.assertEquals( RepositoryFile.SCHEDULABLE_BY_DEFAULT, importHandler.isSchedulable( null, manifestFile ) );
  }

  @Test
  public void testFileIsScheduleInputSource() {
    ExportManifest manifest = mock( ExportManifest.class );
    List<IJobScheduleRequest> scheduleRequests = new ArrayList<>();
    for ( int i = 0; i < 10; i++ ) {
      IJobScheduleRequest jobScheduleRequest = new FakeJobSchedluerRequest();
      jobScheduleRequest.setInputFile( "/public/test/file" + i );
      scheduleRequests.add( jobScheduleRequest );
    }
    Assert.assertFalse( importHandler.fileIsScheduleInputSource( manifest, null ) );

    when( manifest.getScheduleList() ).thenReturn( scheduleRequests );

    Assert.assertFalse( importHandler.fileIsScheduleInputSource( manifest, "/public/file" ) );
    Assert.assertTrue( importHandler.fileIsScheduleInputSource( manifest, "/public/test/file3" ) );
    Assert.assertTrue( importHandler.fileIsScheduleInputSource( manifest, "public/test/file3" ) );
  }

  @Test
  public void testImportJDBCDataSource_logsConnectionNameAndDatabaseTypeWhenDatabaseTypeIsMissing() {
    mockToPentahoSystem( IDatasourceMgmtService.class );

    ExportManifest manifest = new ExportManifest();
    DatabaseConnection databaseConnection = new DatabaseConnection();
    databaseConnection.setName( "NAME_CONN" );
    manifest.addDatasource( databaseConnection );

    importHandler.importJDBCDataSource( manifest );

    verify( logger ).error( Messages.getInstance().getString( "SolutionImportHandler.ConnectionWithoutDatabaseType",
      "NAME_CONN" ) );
  }

  @After
  public void tearDown() throws Exception {
    ImportSession.getSession().getImportedScheduleJobIds().clear();
    PentahoSystem.clearObjectFactory();
  }
  private class FakeJobSchedluerRequest implements IJobScheduleRequest {
    private String inputFile;
    @Override public void setJobId( String jobId ) {

    }

    @Override public String getJobId() {
      return null;
    }

    @Override public void setJobName( String jobName ) {

    }

    @Override public void setDuration( long duration ) {

    }

    @Override public void setJobState( JobState state ) {

    }

    @Override public void setInputFile( String inputFilePath ) {
      inputFile = inputFilePath;
    }

    @Override public void setOutputFile( String outputFilePath ) {

    }

    @Override public Map<String, String> getPdiParameters() {
      return null;
    }

    @Override public void setPdiParameters( Map<String, String> stringStringHashMap ) {

    }

    @Override public void setActionClass( String value ) {

    }

    @Override public String getActionClass() {
      return null;
    }

    @Override public void setTimeZone( String value ) {

    }

    @Override public String getTimeZone() {
      return null;
    }

    @Override public void setSimpleJobTrigger( ISimpleJobTrigger jobTrigger ) {

    }

    @Override public ISimpleJobTrigger getSimpleJobTrigger() {
      return null;
    }

    @Override public void setCronJobTrigger( ICronJobTrigger cron ) {

    }

    @Override public String getInputFile() {
      return inputFile;
    }

    @Override public String getJobName() {
      return null;
    }

    @Override public String getOutputFile() {
      return null;
    }

    @Override public List<IJobScheduleParam> getJobParameters() {
      return null;
    }

    @Override public void setJobParameters( List<IJobScheduleParam> parameters ) {

    }

    @Override public long getDuration() {
      return 0;
    }

    @Override public JobState getJobState() {
      return null;
    }

    @Override public ICronJobTrigger getCronJobTrigger() {
      return null;
    }
  }
}
