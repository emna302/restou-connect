package tn.fstsbz.restou.commun.dto;

import java.time.DayOfWeek;

public record WeeklyMenuEntry(
        DayOfWeek day,
        String title,
        String description,
        String imageFile,
        String updatedAt
) {
}
