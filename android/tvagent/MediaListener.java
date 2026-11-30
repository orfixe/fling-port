// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.service.notification.NotificationListenerService;

/** Only a key for MediaSessionManager.getActiveSessions (what plays now, Link); reads no notifications.
 *  Flingport turns it on over ADB: cmd notification allow_listener app.fling.tv/app.fling.tv.MediaListener */
public final class MediaListener extends NotificationListenerService {}
