package com.example.bpp.voyage.internal.domain;

import com.example.bpp.masterdata.PortView;
import com.example.bpp.masterdata.Ports;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.voyage.VoyagePage;
import com.example.bpp.voyage.VoyageView;
import com.example.bpp.voyage.Voyages;
import com.example.bpp.voyage.internal.persistence.VoyageRepository;
import com.example.bpp.voyage.internal.persistence.VoyageRepository.VoyageRow;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class VoyageService implements Voyages {

    private static final int MAX_PAGE_SIZE = 200;

    private final VoyageRepository voyages;
    private final Vessels vessels;
    private final Trades trades;
    private final Ports ports;

    VoyageService(VoyageRepository voyages, Vessels vessels, Trades trades, Ports ports) {
        this.voyages = voyages;
        this.vessels = vessels;
        this.trades = trades;
        this.ports = ports;
    }

    @Override
    public Optional<VoyageView> findById(long voyageId) {
        return voyages.findById(voyageId).map(this::toView);
    }

    @Override
    public Optional<VoyageView> findByVoyageNo(String voyageNo) {
        return voyages.findByVoyageNo(voyageNo).map(this::toView);
    }

    @Override
    public VoyagePage list(String tradeCode, LocalDate departureFrom, LocalDate departureTo, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative: " + page);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE + ": " + size);
        }
        Long tradeId = null;
        if (tradeCode != null) {
            Optional<TradeView> trade = trades.findByCode(tradeCode);
            if (trade.isEmpty()) {
                return new VoyagePage(List.of(), page, size, 0);
            }
            tradeId = trade.get().id();
        }
        if (departureFrom != null && departureTo != null && departureFrom.isAfter(departureTo)) {
            return new VoyagePage(List.of(), page, size, 0);
        }
        long total = voyages.count(tradeId, departureFrom, departureTo);
        List<VoyageRow> rows = voyages.findPage(tradeId, departureFrom, departureTo, size, (long) page * size);
        return new VoyagePage(toViews(rows), page, size, total);
    }

    private VoyageView toView(VoyageRow row) {
        VesselView vessel = vessels.findById(row.vesselId()).orElseThrow();
        TradeView trade = trades.findById(row.tradeId()).orElseThrow();
        String loadPort = row.loadPortId() == null ? null
                : ports.findById(row.loadPortId()).map(PortView::unlocode).orElseThrow();
        String dischargePort = row.dischargePortId() == null ? null
                : ports.findById(row.dischargePortId()).map(PortView::unlocode).orElseThrow();
        return view(row, vessel.imoNumber(), trade.code(), loadPort, dischargePort);
    }

    /** One query per kind of master data for the whole page. */
    private List<VoyageView> toViews(List<VoyageRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, String> imoNumbers = vessels.list().stream()
                .collect(Collectors.toMap(VesselView::id, VesselView::imoNumber));
        Map<Long, String> tradeCodes = trades.list().stream()
                .collect(Collectors.toMap(TradeView::id, TradeView::code));
        Set<Long> portIds = new HashSet<>();
        for (VoyageRow row : rows) {
            if (row.loadPortId() != null) {
                portIds.add(row.loadPortId());
            }
            if (row.dischargePortId() != null) {
                portIds.add(row.dischargePortId());
            }
        }
        Map<Long, String> unlocodes = ports.findByIds(portIds).stream()
                .collect(Collectors.toMap(PortView::id, PortView::unlocode));
        Function<Long, String> port = id -> id == null ? null : unlocodes.get(id);
        return rows.stream()
                .map(row -> view(row, imoNumbers.get(row.vesselId()), tradeCodes.get(row.tradeId()),
                        port.apply(row.loadPortId()), port.apply(row.dischargePortId())))
                .toList();
    }

    private static VoyageView view(VoyageRow row, String imoNumber, String tradeCode, String loadPort, String dischargePort) {
        return new VoyageView(row.id(), row.voyageNo(), row.vesselId(), imoNumber, row.tradeId(), tradeCode,
                loadPort, dischargePort, row.departureDate(), row.arrivalDate(), row.status());
    }
}
