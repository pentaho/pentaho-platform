<%--
* This program is free software; you can redistribute it and/or modify it under the
* terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
* Foundation.
*
* You should have received a copy of the GNU Lesser General Public License along with this
* program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
* or from the Free Software Foundation, Inc.,
* 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
*
* This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
* without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
* See the GNU Lesser General Public License for more details.
*
* Copyright (c) 2002-2025 Hitachi Vantara. All rights reserved.
--%>

<!DOCTYPE html>
<%@page import="org.pentaho.platform.engine.core.system.PentahoSessionHolder" %>
<%@page import="org.pentaho.platform.util.messages.LocaleHelper"%>
<%@page import="org.owasp.encoder.Encode" %>
<%@page import="java.util.Locale" %>
<%
  String userName = PentahoSessionHolder.getSession().getName();
  Locale locale = LocaleHelper.getLocale();
%>
<html lang="en" class="bootstrap browse-files-perspective">
<head>
<meta charset="utf-8" class="bootstrap">
<title>Browse Files</title>
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="locale" content="<%=Encode.forHtmlAttribute(locale.toString())%>">

<!-- Le styles -->
<link href="css/browser.css" rel="stylesheet">

<!-- We need web context for requirejs and css -->
<script type="text/javascript" src="webcontext.js?context=mantle&cssOnly=true"></script>

<!-- Avoid 'console' errors in browsers that lack a console. -->
<script type="text/javascript">
  if (!(window.console && console.log)) {
    (function () {
      var noop = function () {
      };
      var methods = ['assert', 'debug', 'error', 'info', 'log', 'trace', 'warn'];
      var length = methods.length;
      var console = window.console = {};
      while (length--) {
        console[methods[length]] = noop;
      }
    }());
  }
</script>

<!-- Require File Browser -->
<script type="text/javascript">

  require.config({
    paths: {
      "backbone": "lib/backbone/backbone"
    },
    shim: {
      "backbone": {
        deps: ["common-ui/underscore", "common-ui/jquery"],
        exports: "Backbone"
      }
    }
  });

  function openRepositoryFile(path, mode) {
    if (!path) {
      return;
    }
    if (!mode) {
      mode = "edit";
    }

    // show the opened perspective if this is a supported file type (except for pdf)
    var extension = path.split(".").pop();
    var hasPlugin = window.parent.PluginOptionHelper_hasPlugin(path);
    var filename = path.split('\\').pop().split('/').pop();
    if (window.parent.mantle_isSupportedExtension(extension) && !hasPlugin) {
        window.parent.mantle_showPluginError(filename);
        return;
    }

    // force to open pdf files in another window due to issues with pdf readers in IE browsers
    // via class added on themeResources for IE browsers
    if (!($("body").hasClass("pdfReaderEmbeded") && extension == "pdf")) {
      parent.mantle_setPerspective('opened.perspective');
    }
    window.parent.mantle_openRepositoryFile(path, mode);
  }

  var FileBrowser = null;

  function initBrowser(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, canCreate, canEdit) {
    require(["mantle/browser/browser", "pentaho/csrf/service"], function (pentahoFileBrowser, csrfService) {
      FileBrowser = pentahoFileBrowser;
      FileBrowser.setOpenFileHandler(openRepositoryFile);
      FileBrowser.setContainer($("#fileBrowser"));
      FileBrowser.setShowHiddenFiles(showHiddenFiles);
      FileBrowser.setShowDescriptions(showDescriptions);
      FileBrowser.setCanDownload(canDownload);
      FileBrowser.setCanPublish(canPublish);
      FileBrowser.setCanRead(canRead);
      FileBrowser.setCanCreate(canCreate);
      FileBrowser.setCanEdit(canEdit);

      var open_dir = window.parent.HOME_FOLDER;
      var initialFolderResourceUrl = CONTEXT_PATH + "api/mantle/session-variable?key=scheduler_folder";

      $.ajax({
				url: initialFolderResourceUrl,
				type: "GET",
				cache: false,
				async: true,
				success: function (response) {
					if(response != null && response.length > 0) {

						open_dir = response;

						var headers = {};
                        var csrfToken = csrfService.getToken(initialFolderResourceUrl);
                        if(csrfToken !== null) {
                          headers[csrfToken.header] = csrfToken.token;
                        }

						$.ajax({
							url: initialFolderResourceUrl,
							type: "DELETE",
							cache: false,
							async: true,
                            headers: headers,
							success: function (response) {
							}
						});
					}

					FileBrowser.update(open_dir);
				}
			});

      if (window.parent.mantle_addHandler == undefined) return;

      window.parent.mantle_addHandler("ShowHiddenFilesEvent", function (event) {
        if (event.value != undefined) {
          //Clear the Browse Perspective cache
          window.parent.mantle_isBrowseRepoDirty = true;
          FileBrowser.setShowHiddenFiles(event.value);
          FileBrowser.update(window.parent.HOME_FOLDER);
        }
      });

      window.parent.mantle_addHandler("ShowDescriptionsEvent", function (event) {
        if (event.value != undefined) {
          FileBrowser.updateShowDescriptions(event.value);
        }
      });


      // refresh file list on successful delete
      window.parent.mantle_addHandler("SolutionFileActionEvent", function (event) {
        if (event.action.indexOf('DeleteFileCommand') >= 0 ||
            (event.action.indexOf('RestoreFileCommand') >= 0) ||
            (event.action.indexOf('DeletePermanentFileCommand') >= 0)) {
          if (event.message == 'Success') {
            window.parent.mantle_isBrowseRepoDirty = true;
            refreshFileBrowser(event);
          }
          else {
            window.parent.mantle_showMessage('Error', event.message);
          }
        }
        else if ((event.action.indexOf('ScheduleHelper') >= 0) ||
                (event.action.indexOf('ShareFileCommand') >= 0)) {
            if (event.message == 'Open' || event.message == 'Success') {
                window.parent.mantle_setPerspective('browser.perspective'); // change to browse perspective
            }
        }
        else if (event.action.indexOf('CutFilesCommand') >= 0 ||
                event.action.indexOf('CopyFilesCommand') >= 0) {

            var model = FileBrowser.fileBrowserModel;
            var browserUtils = model.get('browserUtils');
            var fileListModel = model.get('fileListModel');
            var multiSelectItems = cutItems = FileBrowser.concatArray(fileListModel.get("multiSelect"), fileListModel.get("shiftLasso"));

            switch (event.message) {
                case 'Click':
                    switch (event.action) {
                        case "org.pentaho.mantle.client.commands.CutFilesCommand":
                            browserUtils.trackItems(cutItems, multiSelectItems);
                            browserUtils.uiButtonFeedback([$("#cutButton"), $("#cutbutton")], [$("#copyButton")]);
                            break;
                        case "org.pentaho.mantle.client.commands.CopyFilesCommand":
                            browserUtils.trackItems(new Array(), multiSelectItems);
                            browserUtils.uiButtonFeedback([$("#copyButton")], [$("#cutButton"), $("#cutbutton")]);
                            break;
                    }
                    break;
                case 'Success':
                    switch (event.action) {
                        case "org.pentaho.mantle.client.commands.CutFilesCommand":
                            break;
                        case "org.pentaho.mantle.client.commands.CopyFilesCommand":
                            break;
                    }
                    break;
                default:
                    switch (event.action) {
                        case "org.pentaho.mantle.client.commands.PasteFilesCommand":
                            //Handle errors
                            break;
                    }
                    break;
            }
        }
      });

      window.parent.mantle_addHandler("SolutionFolderActionEvent", function (event) {
          // refresh folder list on create new folder / delete folder / import
          if (event.action.indexOf('NewFolderCommand') >= 0 ||
                  event.action.indexOf('DeleteFolderCommand') >= 0 ||
                  event.action.indexOf('ImportFileCommand') >= 0 ||
                  event.action.indexOf('DeleteFolderCommand') >= 0) {
              if (event.message == 'Success') {
                  refreshFileBrowser(event);
              }
              else {
                  window.parent.mantle_showMessage('Error', event.message);
              }
          }
          else if (event.action.indexOf('PasteFilesCommand') >= 0) {
              var model = FileBrowser.fileBrowserModel;
              var browserUtils = model.get('browserUtils');
              var fileListModel = model.get('fileListModel');

              switch (event.message) {
                  case 'Success':
                      switch (event.action) {
                          case "org.pentaho.mantle.client.commands.PasteFilesCommand":
                              refreshFileBrowser(event);
                              break;
                      }
                      break;
                  case 'Click':
                      switch (event.action) {
                          case "org.pentaho.mantle.client.commands.PasteFilesCommand":
                              browserUtils.uiSpinnerFeedback([], [fileListModel]);
                              break;
                      }
                      break;
                  case 'Cancel':
                      switch (event.action) {
                          case "org.pentaho.mantle.client.commands.PasteFilesCommand":
                              browserUtils.uiSpinnerFeedback([fileListModel], []);
                              break;
                      }
                      break;
                  default:
                      switch (event.action) {
                          case "org.pentaho.mantle.client.commands.PasteFilesCommand":
                              //Handle errors
                              window.parent.mantle_showMessage('Error', event.message);
                              browserUtils.uiSpinnerFeedback([fileListModel], []);
                              break;
                      }
                      break;
              }
          }
      });

      window.parent.mantle_addHandler("GenericEvent", function (paramJson) {
        if (paramJson.eventSubType == "OpenFolderEvent") {
          FileBrowser.openFolder(paramJson.stringParam);
        }
        else if (paramJson.eventSubType == "RefreshBrowsePerspectiveEvent") {
          //Clear the Browse Perspective cache
          window.parent.mantle_isBrowseRepoDirty = true;
          FileBrowser.update(null, paramJson.booleanParam); // refresh folder list
        }
        else if (paramJson.eventSubType == "RefreshFolderEvent") {
          FileBrowser.updateFolder(paramJson.stringParam); // refresh specified folder
        }
        else if (paramJson.eventSubType == "RefreshCurrentFolderEvent") {
          FileBrowser.updateData();
        }
        else if (paramJson.eventSubType == "ImportDialogEvent") {
          FileBrowser.update(FileBrowser.fileBrowserModel.getFolderClicked().attr("path")); // refresh folder list
        }
      });
    });
  }

  function refreshFileBrowser(event) {
    if (FileBrowser.fileBrowserModel.getFolderClicked()) {

        //Refresh folders to parent path if deleting a folder
        if ((event.action.indexOf('DeleteFolderCommand') >= 0)) {
            var path = FileBrowser.fileBrowserModel.getFolderClicked().attr("path");
            var parentPath = path.substring(0, path.lastIndexOf("/"));
            FileBrowser.update(parentPath); // refresh folder list
        }
        //Restore to last clicked folder path for all other actions
        else {
            FileBrowser.update(FileBrowser.fileBrowserModel.getFolderClicked().attr("path")); // refresh folder list
        }
    }
    //If no last clicked folder, restore to home folder
    else {
        FileBrowser.update(window.parent.HOME_FOLDER);
    }
  }

  // With the fix BACKLOG-23730, server-side and client-side code uses centralized logic to check if user
  // can download/upload content
  function checkDownload() {
    $.ajax({
      url: CONTEXT_PATH + "api/repo/files/canDownload",
      type: "GET",
      async: true,
      success: function (response) {
        checkShowHiddenFiles(response == "true");
      },
      error: function (response) {
        checkShowHiddenFiles(false);
      }
    });
  }

  function checkShowHiddenFiles(canDownload) {
    $.ajax({
      url: CONTEXT_PATH + "api/user-settings/MANTLE_SHOW_HIDDEN_FILES",
      type: "GET",
      async: true,
      success: function (response, status, xhr) {
        checkShowDescriptions(canDownload, xhr.status == 200 && response);
      },
      error: function () {
        checkShowDescriptions(canDownload, false);
      }
    });
  }

  function checkShowDescriptions(canDownload, showHiddenFiles) {
    $.ajax({
      url: CONTEXT_PATH + "api/user-settings/MANTLE_SHOW_DESCRIPTIONS_FOR_TOOLTIPS",
      type: "GET",
      async: true,
      success: function (response, status, xhr) {
        checkPublish(canDownload, showHiddenFiles, xhr.status == 200 && response);
      },
      error: function () {
        checkPublish(canDownload, showHiddenFiles, false);
      }
    });
  }

  // With the fix BACKLOG-23730, server-side and client-side code uses centralized logic to check if user
  // can download/upload content
  function checkPublish(canDownload, showHiddenFiles, showDescriptions) {
    $.ajax({
      url: CONTEXT_PATH + "api/repo/files/canUpload",
      type: "GET",
      async: true,
      success: function (response) {
        checkCanRead(canDownload, showHiddenFiles, showDescriptions, (response == "true"));
      },
      error: function (response) {
        checkCanRead(canDownload, showHiddenFiles, showDescriptions, false);
      }
    });
  }

  function checkCanRead(canDownload, showHiddenFiles, showDescriptions, canPublish) {
    $.ajax({
      url: CONTEXT_PATH + "api/authorization/action/isauthorized?authAction=org.pentaho.repository.read",
      type: "GET",
      async: true,
      success: function (response) {
        checkCanCreate(canDownload, showHiddenFiles, showDescriptions, canPublish, (response == "true") );
      },
      error: function (response) {
        checkCanCreate(canDownload, showHiddenFiles, showDescriptions, canPublish, false);
      }
    });
  }

  function checkCanCreate(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead) {
    $.ajax({
      url: CONTEXT_PATH + "api/authorization/action/isauthorized?authAction=org.pentaho.repository.create",
      type: "GET",
      async: true,
      success: function (response) {
        checkCanEdit(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, (response == "true") );
      },
      error: function (response) {
        checkCanEdit(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, false);
      }
    });
  }

  // The edit-permission configured in pentaho.xml decides which content-changing actions are shown
  function checkCanEdit(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, canCreate) {
    $.ajax({
      url: CONTEXT_PATH + "api/repo/files/canEdit",
      type: "GET",
      async: true,
      success: function (response) {
        var canEdit = response === "true";

        initBrowser(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, canCreate, canEdit);
      },
      error: function (response) {
        initBrowser(canDownload, showHiddenFiles, showDescriptions, canPublish, canRead, canCreate, false);
      }
    });
  }

  //init component
  checkDownload();

</script>

</head>

<body data-spy="scroll" data-target=".sidebar">


<div class="container-fluid main-container fill-absolute">
  <div id="fileBrowser" class="row-fluid fill-absolute">
  </div>
</div>
</body>
</html>
