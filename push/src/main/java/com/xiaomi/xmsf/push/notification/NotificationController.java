package com.xiaomi.xmsf.push.notification;

import static com.xiaomi.push.service.MyMIPushNotificationHelper.getNotificationTag;
import static com.xiaomi.push.service.MyNotificationIconHelper.KiB;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.elvishew.xlog.Logger;
import com.elvishew.xlog.XLog;
import com.nihility.Global;
import com.nihility.XMPushUtils;
import com.nihility.notification.NotificationManagerEx;
import com.xiaomi.push.service.MyNotificationIconHelper;
import com.xiaomi.xmpush.thrift.PushMetaInfo;
import com.xiaomi.xmpush.thrift.XmPushActionContainer;
import com.xiaomi.xmsf.R;
import com.xiaomi.xmsf.push.utils.Configurations;
import com.xiaomi.xmsf.push.utils.IconConfigurations;
import com.xiaomi.xmsf.utils.ColorUtil;

import top.trumeet.common.utils.CustomConfiguration;
import top.trumeet.common.utils.ImgUtils;
import top.trumeet.mipushframework.main.AdvancedSettingsPage;

import java.io.ByteArrayOutputStream;
import java.io.File;

public class NotificationController {
    private static final Logger logger = XLog.tag("NotificationController").build();

    private static volatile ConversationIconStore conversationIconStore;

    private static final String NOTIFICATION_LARGE_ICON = "mipush_notification";
    private static final String NOTIFICATION_SMALL_ICON = "mipush_small_notification";

    public static final String CHANNEL_WARN = "warn";

    public static NotificationManagerEx getNotificationManagerEx() {
        return NotificationManagerEx.INSTANCE;
    }


    @TargetApi(Build.VERSION_CODES.N)
    private static void updateSummaryNotification(Context context, PushMetaInfo metaInfo, String packageName, String groupId) {
        updateSummaryNotification(context, metaInfo, packageName, groupId, null);
    }

    @TargetApi(Build.VERSION_CODES.N)
    private static void updateSummaryNotification(Context context, PushMetaInfo metaInfo, String packageName, String groupId, Notification latestChild) {
        if (groupId == null) {
            return;
        }
        if (!needGroupOfNotifications(packageName, groupId)) {
            getNotificationManagerEx().cancel(packageName, null, groupId.hashCode());
            return;
        }
        if (latestChild == null) {
            // Reposting after a child was cancelled: rebuild the header
            // from the newest remaining child instead of an empty summary.
            latestChild = latestChildOfGroup(packageName, groupId);
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context,
                getExistsChannelId(context, metaInfo, packageName));
        builder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN);

        builder.setCategory(Notification.CATEGORY_EVENT)
                .setGroupSummary(true)
                .setGroup(groupId);
        // An empty summary makes SystemUI synthesise the collapsed group
        // header from the children: a plain list of "title text" lines
        // with no avatar. Carry the latest child's title, text and large
        // icon (the contact avatar) instead, so the collapsed group
        // looks like the app's own notification: coloured small icon on
        // the left, title over content, avatar on the right. Expanding
        // the group still lists every child.
        if (latestChild != null) {
            Bundle extras = NotificationCompat.getExtras(latestChild);
            CharSequence title = extras == null ? null
                    : extras.getCharSequence(NotificationCompat.EXTRA_TITLE);
            CharSequence text = extras == null ? null
                    : extras.getCharSequence(NotificationCompat.EXTRA_TEXT);
            NotificationCompat.MessagingStyle style =
                    NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(latestChild);
            if (style != null && !style.getMessages().isEmpty()) {
                if (title == null && style.getConversationTitle() != null) {
                    title = style.getConversationTitle();
                }
                NotificationCompat.MessagingStyle.Message last =
                        style.getMessages().get(style.getMessages().size() - 1);
                if (last.getText() != null) {
                    text = last.getText();
                }
            }
            if (title != null) {
                builder.setContentTitle(title);
            }
            if (text != null) {
                builder.setContentText(text);
            }
            Bitmap largeIcon = extras == null ? null
                    : extras.getParcelable(NotificationCompat.EXTRA_LARGE_ICON);
            if (largeIcon != null) {
                builder.setLargeIcon(largeIcon);
            }
            if (latestChild.when > 0) {
                builder.setWhen(latestChild.when).setShowWhen(true);
            }
        }
        notify(context, groupId.hashCode(), packageName, builder, metaInfo, true);
    }

    @Nullable
    @RequiresApi(api = Build.VERSION_CODES.M)
    private static Notification latestChildOfGroup(String packageName, String groupId) {
        StatusBarNotification[] actives =
                getNotificationManagerEx().getActiveNotifications(packageName);
        Notification latest = null;
        if (actives != null) {
            for (StatusBarNotification active : actives) {
                Notification notification = active.getNotification();
                if (!groupId.equals(notification.getGroup())
                        || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                    continue;
                }
                if (latest == null || notification.when >= latest.when) {
                    latest = notification;
                }
            }
        }
        return latest;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    private static boolean needGroupOfNotifications(String packageName, String groupId) {
        int notificationCntInGroup = getNotificationCountOfGroup(packageName, groupId);
        return notificationCntInGroup > 1;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    private static int getNotificationCountOfGroup(String packageName, String groupId) {
        StatusBarNotification[] activeNotifications =
                getNotificationManagerEx().getActiveNotifications(packageName);


        int notificationCntInGroup = 0;
        for (StatusBarNotification statusBarNotification : activeNotifications) {
            if (groupId.equals(statusBarNotification.getNotification().getGroup())) {
                notificationCntInGroup++;
            }
        }
        return notificationCntInGroup;
    }

    public static void publish(Context context, PushMetaInfo metaInfo, int notificationId, String packageName, NotificationCompat.Builder notificationBuilder) {
        String channelId = getExistsChannelId(context, metaInfo, packageName);
        notificationBuilder.setChannelId(channelId);

        // Children alert, the summary does not: with a HIGH-importance
        // channel (see NotificationChannelManager) a new child peeks
        // as a heads-up banner instead of only landing in the shade.
        notificationBuilder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN);
        notificationBuilder.setOnlyAlertOnce(false);

        // Pre-O has no channels, so defaults and priority still decide the alert behavior
        notificationBuilder.setDefaults(Notification.DEFAULT_ALL);
        notificationBuilder.setPriority(Notification.PRIORITY_HIGH);

        Notification notification = notify(context, notificationId, packageName, notificationBuilder, metaInfo, false);

        updateSummaryNotification(context, metaInfo, packageName, notification.getGroup(), notification);
    }

    @NonNull
    public static String getExistsChannelId(Context context, PushMetaInfo metaInfo, String packageName) {
        CustomConfiguration custom = XMPushUtils.getConfiguration(metaInfo);
        String channelId = custom.borrowChannelId(null);
        if (TextUtils.isEmpty(channelId) ||
                getNotificationManagerEx().getNotificationChannel(packageName, channelId) == null) {
            NotificationChannelManager.registerChannelIfNeeded(context, metaInfo, packageName);
            channelId = NotificationChannelManager.getChannelId(metaInfo, packageName);
        }
        return channelId;
    }

    @Nullable
    @RequiresApi(api = Build.VERSION_CODES.M)
    private static Notification repostIfChanged(
            String packageName, int notificationId, Notification notification, boolean isSummary) {
        if (isSummary || !Global.ConfigCenter().isRepostNotificationOnUpdate()) {
            return null;
        }
        String tag = getNotificationTag(packageName);
        StatusBarNotification[] actives = getNotificationManagerEx().getActiveNotifications(packageName);
        if (actives == null) {
            return null;
        }
        for (StatusBarNotification active : actives) {
            if (active == null || active.getId() != notificationId
                    || !TextUtils.equals(active.getTag(), tag)) {
                continue;
            }
            if (hasSameContent(active.getNotification(), notification)) {
                return null;
            }
            Notification replaced = active.getNotification();
            getNotificationManagerEx().cancel(packageName, tag, notificationId);
            return replaced;
        }
        return null;
    }

    /** Android keeps an existing heads-up view on update, so a repost is the only way to show new content. */
    private static boolean hasSameContent(Notification old, Notification current) {
        Bundle oldExtras = NotificationCompat.getExtras(old);
        Bundle currentExtras = NotificationCompat.getExtras(current);
        if (oldExtras == null || currentExtras == null) {
            return false;
        }
        return old.when == current.when
                && TextUtils.equals(oldExtras.getCharSequence(NotificationCompat.EXTRA_TITLE),
                        currentExtras.getCharSequence(NotificationCompat.EXTRA_TITLE))
                && TextUtils.equals(oldExtras.getCharSequence(NotificationCompat.EXTRA_TEXT),
                        currentExtras.getCharSequence(NotificationCompat.EXTRA_TEXT))
                && messageCount(old) == messageCount(current);
    }

    private static int messageCount(Notification notification) {
        NotificationCompat.MessagingStyle style =
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        return style == null ? 0 : style.getMessages().size();
    }

    private static void restoreReplaced(String packageName, int notificationId, @Nullable Notification replaced) {
        if (replaced == null) {
            return;
        }
        try {
            getNotificationManagerEx().notify(
                    packageName, getNotificationTag(packageName), notificationId, replaced);
        } catch (RuntimeException e) {
            logger.e("Failed to restore the previous notification after a failed repost", e);
        }
    }

    private static Notification notify(
            Context context, int notificationId, String packageName,
            NotificationCompat.Builder notificationBuilder, PushMetaInfo metaInfo, boolean isSummary) {
        // Make the behavior consistent with official MIUI
        Bundle extras = new Bundle();
        extras.putString("target_package", packageName);
        if (packageName != null && !packageName.equals(context.getPackageName())) {
            // Proxy notification: the header must name the target app
            // (QQ), not the posting framework ("推送服务"). SystemUI
            // reads the substitution name from this extra; without it
            // the header falls back to the posting app's label.
            CharSequence appName =
                    Global.ApplicationNameCache().getAppName(context, packageName);
            if (!TextUtils.isEmpty(appName)) {
                extras.putCharSequence("android.substName", appName);
            }
        }
        notificationBuilder.addExtras(extras);

        processIcon(context, packageName, notificationBuilder, isSummary);

        CustomConfiguration configuration = XMPushUtils.getConfiguration(metaInfo);
        String iconUri = configuration.notificationLargeIconUri(null);
        if (iconUri == null) iconUri = configuration.conversationIcon(null);
        if (iconUri == null) iconUri = configuration.conversationSenderIcon(null);
        Bitmap largeIcon = getLargeIcon(context, metaInfo, iconUri);
        if (largeIcon != null) {
            notificationBuilder.setLargeIcon(largeIcon);
        }

        // Group summaries mirror the latest child; a subText on the
        // summary would duplicate the header line, so only children
        // carry the rule subText.
        if (!isSummary) {
            String subText = configuration.subText(null);
            buildExtraSubText(context, packageName, notificationBuilder, subText);
        }

        String focusParam = configuration.focusParam(null);
        if (focusParam != null) {
            Bundle focusBundle = new Bundle();
            focusBundle.putString("miui.focus.param", focusParam);

            Bundle picsBundle = new Bundle();
            for (String key : configuration.keys()) {
                if (key.startsWith("miui.focus.pic_")) {
                    String url = configuration.get(key, null);
                    focusBundle.putString(key, url);
                    picsBundle.putParcelable(key,
                            getBitmapFromUri(context, iconUri, 200 * KiB));
                }
            }
            if (!picsBundle.isEmpty()) {
                focusBundle.putBundle("miui.focus.pics", picsBundle);
            }
            notificationBuilder.addExtras(focusBundle);
        }

        notificationBuilder.setAutoCancel(true);
        Notification notification = notificationBuilder.build();
        Notification replaced = repostIfChanged(packageName, notificationId, notification, isSummary);
        try {
            getNotificationManagerEx().notify(
                    packageName, getNotificationTag(packageName), notificationId, notification);
        } catch (RuntimeException e) {
            restoreReplaced(packageName, notificationId, replaced);
            throw e;
        }
        return notification;
    }

    @Nullable
    public static Bitmap getLargeIcon(Context context, PushMetaInfo metaInfo, String iconUri) {
        if (iconUri == null) {
            return null;
        }
        Bitmap largeIcon = Global.IconCache().getBitmap(context, iconUri,
                (context1, iconUri1) -> getBitmapFromUri(context1, iconUri1, 200 * KiB));
        if (largeIcon != null) {
            storeIcon(context, iconUri, largeIcon);
        } else {
            largeIcon = readStoredIcon(context, iconUri);
            if (largeIcon == null) {
                logger.w("Avatar unavailable at " + hostOf(iconUri) + ", no local copy to reuse");
                return null;
            }
            logger.w("Avatar download failed at " + hostOf(iconUri) + ", reused the last downloaded copy");
        }
        return roundLargeIconIfConfigured(metaInfo, largeIcon);
    }

    private static void storeIcon(Context context, String iconUri, Bitmap largeIcon) {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        if (!largeIcon.compress(Bitmap.CompressFormat.PNG, 100, png)) {
            return;
        }
        iconStore(context).write(iconUri, png.toByteArray());
    }

    @Nullable
    private static Bitmap readStoredIcon(Context context, String iconUri) {
        byte[] stored = iconStore(context).read(iconUri);
        if (stored == null) {
            return null;
        }
        return BitmapFactory.decodeByteArray(stored, 0, stored.length);
    }

    private static ConversationIconStore iconStore(Context context) {
        ConversationIconStore store = conversationIconStore;
        if (store == null) {
            synchronized (NotificationController.class) {
                store = conversationIconStore;
                if (store == null) {
                    store = new ConversationIconStore(new File(context.getCacheDir(), "conversation-icons"));
                    conversationIconStore = store;
                }
            }
        }
        return store;
    }

    private static String hostOf(String iconUri) {
        try {
            String host = Uri.parse(iconUri).getHost();
            return host != null ? host : "unknown host";
        } catch (Exception e) {
            return "unknown host";
        }
    }

    public static Bitmap roundLargeIconIfConfigured(PushMetaInfo metaInfo, Bitmap largeIcon) {
        CustomConfiguration custom = XMPushUtils.getConfiguration(metaInfo);
        if (custom.roundLargeIcon(false)) {
            largeIcon = ImgUtils.trimImgToCircle(largeIcon, Color.TRANSPARENT);
        }
        return largeIcon;
    }

    @Nullable
    public static Bitmap getBitmapFromUri(Context context, String iconUri, int maxDownloadBytes) {
        Bitmap bitmap = null;
        if (iconUri != null) {
            if (iconUri.startsWith("http")) {
                MyNotificationIconHelper.GetIconResult result =
                        MyNotificationIconHelper.getIconFromUrl(context, iconUri, maxDownloadBytes);
                if (result != null) {
                    bitmap = result.bitmap;
                }
            } else {
                bitmap = MyNotificationIconHelper.getIconFromUri(context, iconUri);
            }
        }
        return bitmap;
    }

    public static void cancel(Context context, XmPushActionContainer container,
                              int notificationId, String notificationGroup, boolean clearGroup) {
        getNotificationManagerEx().cancel(container.getPackageName(),
                getNotificationTag(container), notificationId);

        if (clearGroup) {
            getNotificationManagerEx().cancel(container.getPackageName(),
                    getNotificationTag(container), notificationGroup.hashCode());
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (notificationGroup != null) {
                XmPushActionContainer copy = container.deepCopy();
                try {
                    Configurations.getInstance().handle(container.packageName, copy);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
                updateSummaryNotification(context, copy.metaInfo, container.getPackageName(), notificationGroup);
            }
        }
    }


    /**
     * @param ctx context
     * @param pkg packageName
     * @return 0 if not processed
     */
    public static int getIconColor(final Context ctx, final String pkg) {
        return Global.IconCache().getAppColor(ctx, pkg, (ctx1, iconBitmap) -> {
            if (iconBitmap == null) {
                return Notification.COLOR_DEFAULT;
            }
            int color = ColorUtil.getIconColor(iconBitmap);
            if (color != Notification.COLOR_DEFAULT) {
                final float[] hsl = new float[3];
                ColorUtils.colorToHSL(color, hsl);
                hsl[1] = 0.94f;
                hsl[2] = Math.min(hsl[2] * 0.6f, 0.31f);
                return ColorUtils.HSLToColor(hsl);
            } else {
                return Notification.COLOR_DEFAULT;
            }
        });
    }


    public static void processIcon(Context context, String packageName, NotificationCompat.Builder notificationBuilder) {
        processIcon(context, packageName, notificationBuilder, false);
    }

    private static void processIcon(Context context, String packageName, NotificationCompat.Builder notificationBuilder, boolean keepLargeIcon) {
        notificationBuilder.setSmallIcon(R.drawable.ic_notifications_black_24dp);
        if ("com.tencent.mobileqq".equals(packageName)) {
            // QQ has no bundled icon and no fallback at all: the
            // framework's ANIP QQ entry is dropped on load (see
            // IconConfigurations), and QQ's own mipush icon
            // resources, icon cache and launcher icon must not be
            // used here either. The QQ small icon comes only from
            // the user's custom icon or subscription icon library,
            // applied on the SystemUI side by NoticeFix; when
            // neither matches, the generic bell placeholder set
            // above is what shows (a small icon is mandatory).
            return;
        }
        if (packageName != null && packageName.equals(context.getPackageName())) {
            // The framework's own notifications keep the redesigned
            // bell; do not fall through to the Xiaomi house logo in
            // the mipush icon resources or an ANIP library entry.
            return;
        }

        // refer: https://dev.mi.com/console/doc/detail?pId=2625#_5_0
        Context pkgContext = null;
        try {
            pkgContext = context.createPackageContext(packageName, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        int largeIconId = getIconId(pkgContext, packageName, NOTIFICATION_LARGE_ICON);
        int smallIconId = getIconId(pkgContext, packageName, NOTIFICATION_SMALL_ICON);

        // The large icon slot is the contact avatar (set by the caller
        // from the rule/conversation icon). Never fill it with the
        // app's own icon: that turned the notification into an
        // icon-only card with no avatar frame.

        // Do not tint with the app icon's dominant colour: on Pixel the
        // system paints the small-icon circle with it (QQ turned red),
        // while the app's own notifications keep the default colour.
        // An explicitly configured icon colour below still applies.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // The icon library takes over globally on the SystemUI
            // side, where NoticeFix replaces the small icon after
            // posting, for child and group-summary notifications
            // alike. What is set here is only the fallback shown
            // when the library has no match (or NoticeFix is off):
            // ANIP icon configuration first, then the app's own
            // mipush icon resources. QQ is the one exception,
            // handled above: no bundled icon, no fallback.
            IconConfigurations.IconConfig iconConfig = Global.IconConfigurations().get(packageName);
            if (iconConfig != null && iconConfig.isEnabled && iconConfig.isEnabledAll) {
                Bitmap iconBitmap = iconConfig.bitmap();
                if (iconBitmap != null) {
                    notificationBuilder.setSmallIcon(IconCompat.createWithBitmap(iconBitmap));
                    // No iconColor tint: icons show exactly as authored,
                    // never recoloured into a coloured circle.
                    return;
                }
            }

            if (smallIconId > 0) {
                notificationBuilder.setSmallIcon(IconCompat.createWithResource(pkgContext, smallIconId));
                return;
            }
            if (largeIconId > 0) {
                notificationBuilder.setSmallIcon(IconCompat.createWithResource(pkgContext, largeIconId));
                return;
            }

            Bitmap iconBitmap = iconConfig == null ? null : iconConfig.bitmap();
            if (iconBitmap != null && iconConfig.isEnabled) {
                notificationBuilder.setSmallIcon(IconCompat.createWithBitmap(iconBitmap));
                return;
            }

            IconCompat iconCache = Global.IconCache().getIconCache(context, packageName, (ctx, b) -> IconCompat.createWithBitmap(b));
            if (iconCache != null) {
                notificationBuilder.setSmallIcon(iconCache);
                return;
            }

            // Last fallback for a proxy notification is the target
            // app's own launcher icon, never the framework's bell or
            // Xiaomi house logo: the small icon must identify the app
            // the push belongs to.
            try {
                android.graphics.drawable.Drawable appIcon =
                        context.getPackageManager().getApplicationIcon(packageName);
                Bitmap appIconBitmap = drawableToBitmap(appIcon);
                if (appIconBitmap != null) {
                    notificationBuilder.setSmallIcon(
                            IconCompat.createWithBitmap(appIconBitmap));
                }
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
    }

    @Nullable
    private static Bitmap drawableToBitmap(
            @Nullable android.graphics.drawable.Drawable drawable) {
        if (drawable == null) {
            return null;
        }
        int width = drawable.getIntrinsicWidth();
        int height = drawable.getIntrinsicHeight();
        if (width <= 0 || height <= 0) {
            width = 144;
            height = 144;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, width, height);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    public static void buildExtraSubText(Context context, String packageName, NotificationCompat.Builder localBuilder, CharSequence text) {
        // Android already shows the app name in the notification header,
        // so defaulting the subText to the app name duplicates it
        // ("QQ · QQ · now"). Only an explicit rule subText is shown,
        // and not when it just repeats the app name.
        if (text == null || "".equals(text)
                || TextUtils.equals(text, Global.ApplicationNameCache().getAppName(context, packageName))) {
            localBuilder.setSubText(null);
            return;
        }
        int color = localBuilder.getColor();
        if (color == Notification.COLOR_DEFAULT) {
            localBuilder.setSubText(text);
            return;
        }
        CharSequence subText = ColorUtil.createColorSubtext(text, color);
        localBuilder.setSubText(subText);
    }

    private static int getIconId(Context context, String packageName, String resourceName) {
        return context.getResources().getIdentifier(resourceName, "drawable", packageName);
    }


    public static void test(Context context, String packageName, String title, String description) {
        NotificationChannelManager.registerChannelIfNeeded(context, new PushMetaInfo(), packageName);

        int id = (int) (System.currentTimeMillis() / 1000L);

        NotificationCompat.Builder localBuilder = new NotificationCompat.Builder(context);

        NotificationCompat.BigTextStyle style = new NotificationCompat.BigTextStyle();
        style.bigText(description);
        style.setBigContentTitle(title);
        localBuilder.setStyle(style);
        localBuilder.setContentTitle(title);
        localBuilder.setContentText(description);
        // The framework's own icon, not the Xiaomi house logo the
        // generic publish path would pick from mipush resources.
        localBuilder.setSmallIcon(R.drawable.ic_notifications_black_24dp);
        localBuilder.setWhen(System.currentTimeMillis());
        localBuilder.setShowWhen(true);

        Intent notifyIntent = new Intent(context, AdvancedSettingsPage.class);
        // Set the Activity to start in a new, empty task
        notifyIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent notifyPendingIntent = PendingIntent.getActivity(
                context, 0, notifyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        localBuilder.setContentIntent(notifyPendingIntent);

        // Same redesigned bell as the large icon, rendered from the
        // vector so small and large stay one design.
        android.graphics.drawable.Drawable bell =
                ContextCompat.getDrawable(context, R.drawable.ic_notifications_black_24dp);
        if (bell != null) {
            int size = 192;
            Bitmap largeIcon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bell.setBounds(0, 0, size, size);
            bell.draw(new Canvas(largeIcon));
            localBuilder.setLargeIcon(largeIcon);
        }

        NotificationController.publish(context, new PushMetaInfo(), id, packageName, localBuilder);
    }

}
