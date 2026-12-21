package cn.bg7qvu.sdutplus.academic.plugin.runtime;
import android.os.ParcelFileDescriptor;
interface IPluginHost {
    ParcelFileDescriptor call(String operationId, String method, in ParcelFileDescriptor payload);
}
