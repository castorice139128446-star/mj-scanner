package org.campusscan.preview;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.os.Parcelable;

/** Fixed external routes only; never use a component or app id supplied by a QR. */
public final class DeviceIntents {
    private DeviceIntents() {}
    public static Intent forCode(DeviceCode code, PackageManager packages) {
        if(code.service==DeviceCode.Service.UJING) {
            // Official scheme dispatcher opens its own scanner using the existing login.
            return new Intent(Intent.ACTION_VIEW,Uri.parse("ujing://index?page=ScanCode"))
                .setPackage("com.midea.vm.washer");
        }
        if(code.service==DeviceCode.Service.PANGGUAI) {
            return new Intent(Intent.ACTION_VIEW,Uri.parse(code.alipayDeviceUri()))
                .setPackage("com.eg.android.AlipayGphone");
        }
        // Experimental: APK 1.5.7 exports this NFC entry for the QR's exact HTTPS host.
        // Passing a URI/NDEF message does not prove the third-party app reaches a device page.
        // No real Tag is fabricated; no start-use/payment action is sent.
        Uri uri=Uri.parse(code.canonical);
        NdefMessage message=new NdefMessage(new NdefRecord[]{NdefRecord.createUri(uri)});
        return new Intent(NfcAdapter.ACTION_NDEF_DISCOVERED,uri)
            .setComponent(new ComponentName("com.xiaolian.prometheus","com.xiaolian.confidential_module.ui.nfc.NFCActivity"))
            .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,new Parcelable[]{message});
    }
}
