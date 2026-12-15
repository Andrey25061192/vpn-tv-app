package de.blinkt.openvpn.api;

import android.content.Intent;
import android.os.ParcelFileDescriptor;

interface IOpenVPNAPIService {
    List<APIVpnProfile> getProfiles();
    void startProfile(String profileUUID);
    boolean addVPNProfile(String name, String config);
    void startVPN(String inlineconfig);
    Intent prepare(String packagename);
    Intent prepareVPNService();
    void disconnect();
    void pause();
    void resume();
}
