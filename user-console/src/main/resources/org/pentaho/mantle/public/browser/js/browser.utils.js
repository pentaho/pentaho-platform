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



define([
  "pentaho/csrf/service"
], function(csrfService) {

  var local = {

    executableTypesUrl: 'api/repos/executableTypes',
    executableTypes: [],
    cutItems: [],
    multiSelectItems: [],

    _init: function () {

      var that = this; // trap this

      var serviceUrl = that.getUrlBase() + that.executableTypesUrl;
      that.getContent(serviceUrl, function (result) {
        that.executableTypes = result.executableFileTypeDto;
        console.log('Executable Types Loaded...');
      }, function (error) {
        console.log(error);
      });
    },

    applyHiddenFileLabelStyle: function (elementsArray) {
      for (var i=0;i<elementsArray.length;i++){
          $("#" + elementsArray[i].attr('id')).addClass("hiddenFileLabel");
      }
    },

    removeHiddenFileLabelStyle: function (elementsArray) {
      for (var i=0;i<elementsArray.length;i++){
          $("#" + elementsArray[i].attr('id')).removeClass("hiddenFileLabel");
      }
    },

    enableElements: function (elementsArray) {
      for (var i=0;i<elementsArray.length;i++){
          elementsArray[i].prop("disabled", false);
      }
    },

    disableElements: function (elementsArray) {
      for (var i=0;i<elementsArray.length;i++){
          elementsArray[i].prop("disabled", true);
      }
    },

    enableSpinners: function (modelsArray) {
      for (var i=0;i<modelsArray.length;i++){
          modelsArray[i].set("runSpinner", true);
      }
    },

    disableSpinners: function (modelsArray) {
      for (var i=0;i<modelsArray.length;i++){
          modelsArray[i].set("runSpinner", false);
          modelsArray[i].updateData();
      }
    },

    resetCutItemsStyle: function () {
      var that = this; // trap this
      var elementsArray = [];
      for (var i=0;i<that.cutItems.length;i++){
          elementsArray.push(that.cutItems[i].obj);
      }
      that.removeHiddenFileLabelStyle(elementsArray);
    },

    applyCutItemsStyle: function () {
        var that = this; // trap this
        var elementsArray = [];
        for (var i=0;i<that.cutItems.length;i++){
            elementsArray.push(that.cutItems[i].obj);
        }
        that.applyHiddenFileLabelStyle(elementsArray);
    },

    trackItems: function (cutItems, multiSelectItems) {
      var that = this; // trap this
      // remove hiddenFileLabel class
      that.resetCutItemsStyle();
      //reset cutItems to currently cut items
      that.cutItems = cutItems;
      //keep track of previously selected items
      that.multiSelectItems = multiSelectItems;
      //apply hiddenFileLable class to currently cut items
      that.applyCutItemsStyle();
    },

    uiButtonFeedback: function (elementsToDisableArray, elementsToEnableArray) {
      var that = this; // trap this
      that.enableElements(elementsToEnableArray);
      that.disableElements(elementsToDisableArray);
    },

    uiSpinnerFeedback: function (modelsToDisableSpinnerArray, modelsToEnableSpinnerArray) {
      var that = this; // trap this
      that.enableSpinners(modelsToEnableSpinnerArray);
      that.disableSpinners(modelsToDisableSpinnerArray);
    },

    getUrlBase: function () {
      return window.location.pathname.substring(0, window.location.pathname.indexOf("/mantle/")) + "/";
    },

    getContent: function (serviceUrl, successCallback, errorCallback, beforeSendCallback, isProtected) {
      this._makeAjaxCall("GET", "json", serviceUrl, true, successCallback, errorCallback, beforeSendCallback, isProtected);
    },

    putContent: function (serviceUrl, successCallback, errorCallback, beforeSendCallback, isProtected) {
      this._makeAjaxCall("POST", "json", serviceUrl, true, successCallback, errorCallback, beforeSendCallback, isProtected);
    },

    _makeAjaxCall: function (type, dataType, serviceUrl, async, successCallback, errorCallback, beforeSendCallback, isProtected) {
      var now = new Date();
      var url = serviceUrl + (serviceUrl.indexOf("?") > -1 ? "&" : "?") + "ts=" + now.getTime();

      var headers = {};
      if(isProtected) {
        var csrfToken = csrfService.getToken(url);
        if(csrfToken !== null) {
          headers[csrfToken.header] = csrfToken.token;
        }
      }

      $.ajax({
        type: type,
        dataType: dataType,
        url: url,
        async: async,
        headers: headers,
        success: function (result) {
          if (successCallback) {
            successCallback(result);
          }
        },
        error: function (err) {
          console.log(err);
          if (errorCallback) {
            errorCallback(err);
          }
        },
        beforeSend: function () {
          if (beforeSendCallback) {
            beforeSendCallback();
          }
        }
      });
    },

    isFileExecutable: function (fileExtension) {
      var isExecutable = false;
      $.each(this.executableTypes, function (idx, type) {
        if (fileExtension == type.extension) {
          isExecutable = true;
          return false; // break the $.each loop
        }
      });
      return isExecutable;
    },

    isScheduleAllowed: function (fileExtension) {
      var isExecutable = this.isFileExecutable(fileExtension);
      var canSchedule = false;
      $.each(this.executableTypes, function (idx, type) {
        if (fileExtension == type.extension) {
          canSchedule = type.canSchedule;
          return false; // break the $.each loop
        }
      });
      return isExecutable && canSchedule;
    },

    isEditAllowed: function (fileExtension) {
      var isExecutable = this.isFileExecutable(fileExtension);
      var canEdit = false;
      $.each(this.executableTypes, function (idx, type) {
        if (fileExtension == type.extension) {
          canEdit = type.canEdit;
          return false; // break the $.each loop
        }
      });
      return isExecutable && canEdit;
    }
  };

  var BrowserUtils = function () {
    this._init();
  }
  BrowserUtils.prototype = local;

  /**
   * Shows the separators that split two groups of visible buttons and hides the ones that do not, e.g. after every
   * button of a group was hidden, or shown again.
   */
  BrowserUtils.updateSeparators = function () {
    var hasVisibleButton = false;
    var pendingSeparator = null;

    $("#fileBrowserButtons .body").children().each(function () {
      var $item = $(this);
      if ($item.hasClass("separator")) {
        $item.hide();

        if (hasVisibleButton) {
          pendingSeparator = $item;
          hasVisibleButton = false;
        }
      } else if ($item.css("display") !== "none") {
        if (pendingSeparator) {
          pendingSeparator.show();
          pendingSeparator = null;
        }

        hasVisibleButton = true;
      }
    });
  };

  /**
   * Shows each button whose permission the user has, hides the others, and updates the separators around them.
   * The edit action requires the edit permission (edit-permission in pentaho.xml); the other content-changing
   * actions require the Create Content permission.
   *
   * @param {Array<{id: string, requiresEdit?: boolean, requiresCreate?: boolean}>} buttons the buttons of a button type
   * @param {boolean} canEdit whether the user has the edit permission
   * @param {boolean} canCreate whether the user has the Create Content permission
   */
  BrowserUtils.applyPermissions = function (buttons, canEdit, canCreate) {
    var toggle = function (requires, allowed) {
      $(buttons
        .filter((button) => button[requires])
        .map((button) => "#" + button.id)
        .join(",")
      ).toggle(allowed);
    };

    toggle("requiresEdit", canEdit);
    toggle("requiresCreate", canCreate);

    BrowserUtils.updateSeparators();
  };

  return BrowserUtils;

});
