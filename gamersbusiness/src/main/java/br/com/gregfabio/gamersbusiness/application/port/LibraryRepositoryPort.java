package br.com.gregfabio.gamersbusiness.application.port;

import java.util.List;
import java.util.Optional;

import br.com.gregfabio.gamersbusiness.domain.model.LibraryEntry;
import br.com.gregfabio.gamersbusiness.domain.model.PageRequest;
import br.com.gregfabio.gamersbusiness.domain.model.PageResult;

public interface LibraryRepositoryPort {
    boolean existsByUserIdAndGameId(long userId, long gameId);

    Optional<LibraryEntry> findByIdAndUserId(long id, long userId);

    PageResult<LibraryEntry> findByUserId(long userId, PageRequest page);

    List<LibraryEntry> findAllByUserId(long userId);

    List<Long> findUserIdsWithEntries();

    LibraryEntry save(LibraryEntry entry);

    void deleteById(long id);
}
