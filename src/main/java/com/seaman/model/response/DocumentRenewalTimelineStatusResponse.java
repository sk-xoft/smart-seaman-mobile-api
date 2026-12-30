package com.seaman.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DocumentRenewalTimelineStatusResponse {
    private String requestNo;
    private String documentMobileStatusCode;
    private Boolean isPassed;
    private Timeline timeline = new Timeline();
    private List<DocumentRequestItemResponse> items = new ArrayList<>();
    private String trackingNo;
    private Tracking tracking;

    @Getter @Setter
    public static class Timeline {
        @JsonProperty("date_time")
        private String dateTime = "";
        private String note = "";
    }

    @Getter @Setter
    public static class Tracking {
        private String status;
        private String provider = "Thailand Post";
        private List<TrackingEvent> events = new ArrayList<>();
        private String lastUpdated = "";
    }

    @Getter @Setter
    public static class TrackingEvent {
        private String time;
        private String status;
        private String location;
        private String postcode;
        private String statusCode;
        private boolean current;
    }
}
