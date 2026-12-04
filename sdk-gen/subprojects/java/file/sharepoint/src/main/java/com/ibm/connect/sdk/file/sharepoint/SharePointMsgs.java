/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2026                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.file.sharepoint;

import com.ibm.connect.sdk.util.ResourceBundleHelper;

/**
 * Localized messages for the SharePoint connector.
 */
public enum SharePointMsgs implements ResourceBundleHelper.MessageFormatter<SharePointMsgs>
{
    /**
     * File not found in SharePoint.
     */
    FILE_NOT_FOUND,

    /**
     * Folder not found in SharePoint.
     */
    FOLDER_NOT_FOUND,

    /**
     * Site not found in SharePoint.
     */
    SITE_NOT_FOUND,

    /**
     * Drive not found in SharePoint.
     */
    DRIVE_NOT_FOUND;

    private static final ResourceBundleHelper<SharePointMsgs> BUNDLE = new ResourceBundleHelper<>(SharePointMsgs.class);

    /**
     * {@inheritDoc}
     */
    @Override
    public String format(Object... args)
    {
        return BUNDLE.format(this, args);
    }

}
