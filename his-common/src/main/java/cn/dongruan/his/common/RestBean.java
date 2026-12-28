package cn.dongruan.his.common;

import java.util.Collection;

/** Compatibility envelope for the teaching UI. The list property holds the payload. */
public record RestBean<T>(T list, long totalCount, String msg, int status) {
    public RestBean(T payload) {
        this(payload, payload instanceof Collection<?> c ? c.size() : payload == null ? 0 : 1, "", 200);
    }
}
