package de.blinkt.openvpn.api;

import android.content.Intent;

interface IOpenVPNAPIService {
    void startProfile(String profileUUID);
    boolean addVPNProfile(String name, String config);
    void startVPN(String inlineconfig);
    Intent prepare(String packagename);
    Intent prepareVPNService();
    void disconnect();
    void pause();
    void resume();
}
