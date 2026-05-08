package com.walk.app.route;

import android.content.Context;
import android.util.Log;

import com.amap.api.maps.model.LatLng;
import com.amap.api.services.core.LatLonPoint;
import com.amap.api.services.core.PoiItem;
import com.amap.api.services.poisearch.PoiResult;
import com.amap.api.services.poisearch.PoiSearch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class PoiSearchHelper {

    private static final double EARTH_RADIUS = 6371000.0;

    public static List<LatLng> findWaypointPois(Context context, LatLng startPoint, double targetDistanceKm) {
        int searchRadius = (int) Math.max(2000, Math.min(20000, targetDistanceKm * 1500));
        List<PoiItem> pois = searchNearbyPois(context, startPoint, searchRadius);
        Log.d("RouteGenerator", "Found " + pois.size() + " POIs within " + searchRadius + " m");
        List<PoiItem> filtered = filterResidentialPois(pois);
        List<LatLng> waypoints = selectWaypointPois(startPoint, filtered, targetDistanceKm);
        if (waypoints.isEmpty() && !pois.isEmpty()) {
            Log.d("RouteGenerator", "Filtered POIs too few, trying unfiltered");
            waypoints = selectWaypointPois(startPoint, pois, targetDistanceKm);
        }
        return waypoints;
    }

    private static List<PoiItem> searchNearbyPois(Context context, LatLng center, int radius) {
        final CountDownLatch latch = new CountDownLatch(1);
        final List<PoiItem> result = new ArrayList<>();
        try {
            PoiSearch.Query query = new PoiSearch.Query("", "", "");
            query.setPageSize(50);
            query.setPageNum(0);
            PoiSearch.SearchBound bound = new PoiSearch.SearchBound(new LatLonPoint(center.latitude, center.longitude), radius);
            PoiSearch poiSearch = new PoiSearch(context, query);
            poiSearch.setBound(bound);
            poiSearch.setOnPoiSearchListener(new PoiSearch.OnPoiSearchListener() {
                @Override
                public void onPoiSearched(PoiResult poiResult, int rCode) {
                    if (poiResult != null && poiResult.getPois() != null) {
                        result.addAll(poiResult.getPois());
                    }
                    latch.countDown();
                }
                @Override
                public void onPoiItemSearched(PoiItem poiItem, int rCode) {}
            });
            poiSearch.searchPOIAsyn();
        } catch (Exception e) {
            e.printStackTrace();
            latch.countDown();
        }
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
        return result;
    }

    private static List<PoiItem> filterResidentialPois(List<PoiItem> pois) {
        List<PoiItem> result = new ArrayList<>();
        for (PoiItem poi : pois) {
            String typeDes = poi.getTypeDes();
            String title = poi.getTitle();
            boolean isResidential = false;
            if (typeDes != null && (typeDes.contains("住宅小区") || typeDes.contains("住宅区") ||
                    typeDes.contains("宿舍") || typeDes.contains("别墅"))) {
                isResidential = true;
            }
            if (title != null && (title.contains("小区") || title.contains("公寓"))) {
                isResidential = true;
            }
            if (!isResidential) {
                result.add(poi);
            }
        }
        return result;
    }

    private static List<LatLng> selectWaypointPois(LatLng startPoint, List<PoiItem> pois, double targetDistanceKm) {
        double targetMeters = targetDistanceKm * 1000;
        double minDist = 300.0;
        double maxDist = Math.min(10000.0, Math.max(1000.0, targetMeters * 0.8));

        List<Candidate> candidates = new ArrayList<>();
        for (PoiItem poi : pois) {
            LatLng point = new LatLng(poi.getLatLonPoint().getLatitude(), poi.getLatLonPoint().getLongitude());
            double dist = calculateDistance(startPoint, point);
            if (dist < minDist || dist > maxDist) continue;
            double bearing = calculateBearing(startPoint, point);
            candidates.add(new Candidate(point, dist, bearing));
        }

        if (candidates.size() < 3) return Collections.emptyList();

        // 按距离降序，优先选远的 POI，让路线覆盖更大范围
        Collections.sort(candidates, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                return Double.compare(b.distance, a.distance);
            }
        });

        int numPoints = Math.min(6, Math.max(3, candidates.size() / 3));
        List<Candidate> selected = new ArrayList<>();

        for (Candidate c : candidates) {
            if (selected.size() >= numPoints) break;
            boolean tooClose = false;
            for (Candidate s : selected) {
                double diff = Math.abs(((c.bearing - s.bearing + 540) % 360) - 180);
                if (diff < 35) {
                    tooClose = true;
                    break;
                }
            }
            if (!tooClose) {
                selected.add(c);
            }
        }

        Log.d("RouteGenerator", "Selected " + selected.size() + "/" + numPoints + " POIs, maxDist=" + (int) maxDist + "m");
        for (int i = 0; i < selected.size(); i++) {
            Candidate c = selected.get(i);
            Log.d("RouteGenerator", "  POI " + i + ": dist=" + (int) c.distance + "m, bearing=" + (int) c.bearing);
        }

        if (selected.size() >= 3) {
            Collections.sort(selected, new Comparator<Candidate>() {
                @Override
                public int compare(Candidate a, Candidate b) {
                    return Double.compare(a.bearing, b.bearing);
                }
            });
            List<LatLng> waypoints = new ArrayList<>();
            for (Candidate c : selected) waypoints.add(c.point);
            return waypoints;
        }
        return Collections.emptyList();
    }

    private static double calculateDistance(LatLng p1, LatLng p2) {
        double lat1 = Math.toRadians(p1.latitude);
        double lat2 = Math.toRadians(p2.latitude);
        double deltaLat = lat2 - lat1;
        double deltaLon = Math.toRadians(p2.longitude - p1.longitude);
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2) +
                Math.cos(lat1) * Math.cos(lat2) *
                        Math.sin(deltaLon / 2) * Math.sin(deltaLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS * c;
    }

    private static double calculateBearing(LatLng from, LatLng to) {
        double lat1 = Math.toRadians(from.latitude);
        double lat2 = Math.toRadians(to.latitude);
        double deltaLon = Math.toRadians(to.longitude - from.longitude);
        double y = Math.sin(deltaLon) * Math.cos(lat2);
        double x = Math.cos(lat1) * Math.sin(lat2) -
                Math.sin(lat1) * Math.cos(lat2) * Math.cos(deltaLon);
        double bearing = Math.toDegrees(Math.atan2(y, x));
        return (bearing + 360) % 360;
    }

    private static class Candidate {
        final LatLng point;
        final double distance;
        final double bearing;

        Candidate(LatLng point, double distance, double bearing) {
            this.point = point;
            this.distance = distance;
            this.bearing = bearing;
        }
    }
}
