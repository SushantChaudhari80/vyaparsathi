package in.vyaparsetu.backend.devices;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DeviceTokenRepository extends JpaRepository<DeviceToken, Long> {

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = """
                    INSERT INTO device_tokens(
                        user_id, fcm_token, platform, device_name, is_active, last_seen_at
                    )
                    VALUES (
                        :userId, :fcmToken, :platform, :deviceName, TRUE, CURRENT_TIMESTAMP
                    )
                    ON CONFLICT (fcm_token) DO UPDATE
                    SET user_id = EXCLUDED.user_id,
                        platform = EXCLUDED.platform,
                        device_name = EXCLUDED.device_name,
                        is_active = TRUE,
                        last_seen_at = CURRENT_TIMESTAMP
                    """,
            nativeQuery = true)
    int registerOrRefresh(
            @Param("userId") long userId,
            @Param("fcmToken") String fcmToken,
            @Param("platform") String platform,
            @Param("deviceName") String deviceName);

    Optional<DeviceToken> findByFcmToken(String fcmToken);

    List<DeviceToken> findAllByUserIdAndActiveTrueOrderByLastSeenAtDesc(long userId);

    Optional<DeviceToken> findByIdAndUserId(long id, long userId);
}
