package android.car.hardware;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Compile-only stub for the Automotive Car API. */
public final class CarPropertyConfig<T> {
    public static final int VEHICLE_PROPERTY_ACCESS_NONE = 0;
    public static final int VEHICLE_PROPERTY_ACCESS_READ = 1;
    public static final int VEHICLE_PROPERTY_ACCESS_WRITE = 2;
    public static final int VEHICLE_PROPERTY_ACCESS_READ_WRITE = 3;

    public CarPropertyConfig() {
    }

    public int getPropertyId() {
        throw new UnsupportedOperationException("stub");
    }

    public int getAccess() {
        throw new UnsupportedOperationException("stub");
    }

    public Class<T> getPropertyType() {
        throw new UnsupportedOperationException("stub");
    }

    public int[] getAreaIds() {
        return new int[0];
    }

    public List<Integer> getConfigArray() {
        return Collections.emptyList();
    }

    public ArrayList<Integer> getConfigArrayCompat() {
        return new ArrayList<>();
    }
}
