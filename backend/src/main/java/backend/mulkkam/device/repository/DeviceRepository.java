package backend.mulkkam.device.repository;

import backend.mulkkam.common.domain.DevicePlatform;
import backend.mulkkam.device.domain.Device;
import backend.mulkkam.device.dto.DeviceTokenRow;
import backend.mulkkam.member.domain.Member;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<Device, Long> {

    Optional<Device> findByDeviceUuidAndMemberId(String deviceUuid, Long memberId);

    List<Device> findAllByMember(Member member);

    List<Device> findAllByMemberId(Long memberId);

    void deleteByMember(Member member);

    void deleteByMemberIdAndDeviceUuid(Long memberId, String deviceUuid);

    @Query("""
            SELECT new backend.mulkkam.device.dto.DeviceTokenRow(d.member.id, d.token)
            FROM Device d
            WHERE d.member.id IN :memberIds
              AND d.platform = :platform
              AND d.token IS NOT NULL
            """)
    List<DeviceTokenRow> findAllTokenRowsByMemberIdInAndPlatform(
            @Param("memberIds") List<Long> memberIds,
            @Param("platform") DevicePlatform platform
    );

    @Query("""
            SELECT d.token
            FROM Device d
            WHERE d.member.id IN :memberIds
              AND d.platform = :platform
            """)
    List<String> findAllTokenByMemberIdInAndPlatform(
            @Param("memberIds") List<Long> memberIds,
            @Param("platform") DevicePlatform platform
    );
}
