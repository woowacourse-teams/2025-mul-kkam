package backend.mulkkam.common.domain;

public enum DevicePlatform {
    ANDROID,
    IOS;

    public boolean isIos() {
        return this == IOS;
    }
}
