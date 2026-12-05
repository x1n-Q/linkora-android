package top.linkora.pccontrol.contract;

import android.app.PendingIntent;

/** Recovery handle exposed only through the signature-protected host service. */
interface IPcControlExtensionHost {
    PendingIntent recoveryIntent();
    boolean isListening();
}
