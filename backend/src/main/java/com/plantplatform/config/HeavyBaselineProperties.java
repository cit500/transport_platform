package com.plantplatform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** 首页重车通行实时判定所使用的默认基准重车参数。 */
@Component
@ConfigurationProperties(prefix = "app.heavy.baseline-vehicle")
public class HeavyBaselineProperties {
    private String profileName = "基准重车（100t）";
    private double grossWeightTon = 100.0;
    private int axleCount = 6;
    private double vehicleLengthM = 18.0;
    private double vehicleWidthM = 3.2;
    private double vehicleHeightM = 4.5;
    private double plannedSpeedKmh = 30.0;

    public String getProfileName() { return profileName; }
    public void setProfileName(String profileName) { this.profileName = profileName; }
    public double getGrossWeightTon() { return grossWeightTon; }
    public void setGrossWeightTon(double grossWeightTon) { this.grossWeightTon = grossWeightTon; }
    public int getAxleCount() { return axleCount; }
    public void setAxleCount(int axleCount) { this.axleCount = axleCount; }
    public double getVehicleLengthM() { return vehicleLengthM; }
    public void setVehicleLengthM(double vehicleLengthM) { this.vehicleLengthM = vehicleLengthM; }
    public double getVehicleWidthM() { return vehicleWidthM; }
    public void setVehicleWidthM(double vehicleWidthM) { this.vehicleWidthM = vehicleWidthM; }
    public double getVehicleHeightM() { return vehicleHeightM; }
    public void setVehicleHeightM(double vehicleHeightM) { this.vehicleHeightM = vehicleHeightM; }
    public double getPlannedSpeedKmh() { return plannedSpeedKmh; }
    public void setPlannedSpeedKmh(double plannedSpeedKmh) { this.plannedSpeedKmh = plannedSpeedKmh; }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("profileName", profileName);
        map.put("grossWeightTon", grossWeightTon);
        map.put("axleCount", axleCount);
        map.put("vehicleLengthM", vehicleLengthM);
        map.put("vehicleWidthM", vehicleWidthM);
        map.put("vehicleHeightM", vehicleHeightM);
        map.put("plannedSpeedKmh", plannedSpeedKmh);
        return map;
    }
}
