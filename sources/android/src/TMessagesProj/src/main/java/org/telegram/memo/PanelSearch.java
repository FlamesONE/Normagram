package org.telegram.memo;

import java.util.*;
import org.json.*;
import org.telegram.messenger.R;
import static org.telegram.messenger.LocaleController.getString;

final class PanelSearch {
    static String normal(String text){
        return text.toLowerCase(Locale.ROOT).replace('ё','е').replaceAll("[^а-яa-z0-9]+"," ").trim();
    }
    static boolean matches(String query,String text){
        var hay=normal(text).split(" ");
        for(String part:normal(query).split(" ")){
            boolean found=false;
            for(String word:hay)if(word.startsWith(part) || part.length()>=5 && word.length()>=5 &&
                    word.startsWith(part.substring(0,part.length()-2))){found=true;break;}
            if(!found)return false;
        }
        return true;
    }
    static String aliases(int page,String key){
        String group=page==R.string.NormaGhost?"невидимка приватность инкогнито скрытность privacy invisible incognito":
                page==R.string.NormaHistory?"архив корзина сообщения сохранение archive trash deleted":
                page==R.string.NormaMediaSection?"мультимедиа media":
                page==R.string.NormaLook?"стиль вид оформление метки style theme appearance":
                page==R.string.NormaFilters?"бан блокировка правила спам block spam rules":
                page==R.string.NormaTools?"меню действия инструменты options actions tools":"чаты диалоги переписка conversations messages";
        return group+" "+switch(key){
            case "hide_read" -> "галочки прочитано чтение receipts";
            case "hide_online" -> "сеть статус присутствие presence";
            case "hide_typing" -> "печатает набор текста typing";
            case "save_edits" -> "правки версии изменения revisions";
            case "notes" -> "записки напоминания reminders";
            case "message_menu" -> "порядок переставить сортировка reorder";
            case "round_video_quality" -> "кружки запись видео recording round камера зум частота кадров микрофон fps zoom bitrate camera";
            case "voice_resume" -> "голосовые аудио voice кружки позиция продолжить playback";
            case "voice_autoplay" -> "кружки голосовые voice подряд авто воспроизведение next";
            case "filter_show" -> "заглушка скрытые раскрыть сколько показать collapse placeholder";
            case "beacon_words" -> "маячки ключевые слова упоминания имя уведомления звук keywords mentions beacon alerts";
            case "beacon_muted" -> "маячки без звука тихие чаты уведомления muted keywords beacon";
            case "keep_deleted_notification" -> "уведомления удаленные остаются шторка notification deleted keep";
            case "unanswered_hours" -> "без ответа ждут ответить забыл reply waiting unanswered";
            case "swipe_right" -> "свайп жест смахивание список архив закрепить прочитать gesture swipe";
            case "round_light" -> "видео кружки запись recording яркость темнота вспышка flash brightness";
            case "bubble_width","bubble_radius","avatar_radius","compact_chats","deleted_opacity" -> "пузырь ширина радиус углы аватарка размер плотный видимость прозрачность density bubble avatar radius";
            case "night_schedule" -> "ночная темная тема расписание night dark schedule";
            case "vault_save","vault_load","vault_weekly","vault_check" -> "резервная копия бэкап перенос история база архив восстановить mac backup restore transfer database weekly";
            case "stream_mode" -> "стрим трансляция запись экрана скриншот демонстрация obs screen recording share screenshot";
            case "original_look" -> "иконка значок название маскировка телеграм icon name telegram disguise original launcher";
            case "delivery" -> "пуш push уведомления firebase fcm google соединение служба быстро connection";
            case "recording","battery" -> "фон батарея энергия ограничение работает запись состояние background battery status";
            default -> key.replace('_',' ');
        };
    }
    static Map<String,Boolean> preset(int index){
        var values=new LinkedHashMap<String,Boolean>();
        for(String key:new String[]{"save_deleted","save_edits","save_media","save_bots","save_expired","save_read_dates","save_last_seen"})
            values.put(key,index==2);
        values.put("enabled",index!=0);
        if(index!=0)for(String key:new String[]{"hide_read","hide_story_views","hide_online","hide_typing","read_after_reply","read_after_reaction","read_after_poll"})
            values.put(key,key.startsWith("hide_"));
        return values;
    }
    record Entry(int section,int label,String key,Object value,Object standard,boolean ghost){
        boolean changed(){return standard!=null && !String.valueOf(standard).equals(String.valueOf(value));}
        boolean hit(String query){return matches(query,getString(label)+" "+getString(section)+" "+key+" "+aliases(section,key));}
    }
}
