package ru.levin.manager.apiManager;

import java.util.function.Consumer;

public class ClientAPI {
    
    public ClientAPI(String version, int port) {
        // Boş bırakıyoruz, sadece derleme için var
    }

    public void addPlayer(String playerName) {
    }

    public void removePlayer(String playerName) {
    }

    public void isClientUserAsync(String name, Consumer<Boolean> callback) {
        // Sonucu her zaman false dön ki kimseyi client kullanıcısı sanmasın
        if (callback != null) {
            callback.accept(false); 
        }
    }

    public void shutdown() {
    }
}
